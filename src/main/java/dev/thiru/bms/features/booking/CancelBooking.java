package dev.thiru.bms.features.booking;

import dev.thiru.bms.kernel.DomainException;
import dev.thiru.bms.kernel.SeatId;
import dev.thiru.bms.kernel.booking.Booking;
import dev.thiru.bms.kernel.booking.BookingStatus;
import dev.thiru.bms.kernel.catalog.Show;
import dev.thiru.bms.kernel.payment.Payment;
import dev.thiru.bms.ports.Db;
import dev.thiru.bms.ports.Db.Tx;
import dev.thiru.bms.ports.PaymentGateway;
import dev.thiru.bms.ports.SeatEvent;
import dev.thiru.bms.ports.SeatEvents;
import in.jolt.PlanContext;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Owner cancellation with the time-based refund of SPEC section 4 ({@code RefundPolicy}, applied by
 * {@link Booking#cancelByOwner}). The gateway refund runs inside the transaction, so a gateway
 * failure rolls the cancellation back.
 */
final class CancelBooking {

    private final Db db;
    private final PaymentGateway gateway;
    private final SeatEvents events;
    private final Clock clock;

    CancelBooking(Db db, PaymentGateway gateway, SeatEvents events, Clock clock) {
        this.db = db;
        this.gateway = gateway;
        this.events = events;
        this.clock = clock;
    }

    Booking execute(long userId, String bookingId) {
        return db.inTransaction(tx -> run(tx, userId, bookingId, null)).orThrow();
    }

    BookingQueries.BookingView preview(long userId, String bookingId, PlanContext plan) {
        return db.inDryRunTransaction(
                tx -> {
                    Booking cancelled = run(tx, userId, bookingId, plan).orThrow();
                    return new BookingQueries.BookingView(
                            cancelled, BookingSql.showInfo(tx, cancelled.showId()));
                });
    }

    private Outcome<Booking> run(Tx tx, long userId, String bookingId, PlanContext plan) {
        Instant now = clock.instant();
        boolean dryRun = plan != null && plan.isDryRun();
        Booking booking = BookingOps.owned(tx, bookingId, userId);
        if (booking.status().isOpen() && booking.isExpiredAt(now)) {
            if (!dryRun) {
                BookingOps.expire(tx, events, booking, now);
            }
            return Outcome.fail(DomainException.bookingState("Booking has expired"));
        }
        Show show = BookingSql.show(tx, booking.showId()).orElseThrow();
        BookingStatus before = booking.status();
        Booking cancelled =
                BookingOps.apply(tx, booking, b -> b.cancelByOwner(now, show.startsAt()));
        if (dryRun) {
            plan.effect(
                    "booking_cancel",
                    Map.of(
                            "bookingId",
                            bookingId,
                            "status",
                            cancelled.status().name(),
                            "refundAmount",
                            cancelled.refundAmount()));
        }
        if (before == BookingStatus.CONFIRMED && cancelled.refundAmount() > 0) {
            Payment payment = BookingSql.latestPayment(tx, bookingId).orElseThrow();
            if (dryRun) {
                plan.effect(
                        "gateway_refund",
                        Map.of("bookingId", bookingId, "amount", cancelled.refundAmount()));
            } else {
                gateway.refund(payment.gatewayRef(), cancelled.refundAmount());
            }
            BookingSql.updatePayment(tx, payment.refund(cancelled.refundAmount(), now));
        }
        List<SeatId> freed = BookingSql.deleteLocks(tx, booking.holdId());
        if (dryRun) {
            if (!freed.isEmpty()) {
                plan.effect(
                        "seat_release",
                        Map.of(
                                "showId",
                                booking.showId(),
                                "seats",
                                freed.stream().map(SeatId::toString).toList()));
            }
        } else {
            BookingOps.released(tx, events, booking.showId(), freed, SeatEvent.Reason.CANCELLED);
        }
        return Outcome.ok(cancelled);
    }
}
