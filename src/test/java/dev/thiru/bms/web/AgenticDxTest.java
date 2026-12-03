package dev.thiru.bms.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.thiru.bms.testing.SliceKit;
import in.jolt.App;
import in.jolt.Contracts;
import in.jolt.Jolt;
import in.jolt.JoltConfig;
import in.jolt.OutcomeMap;
import in.jolt.auth.JwtAuth;
import in.jolt.auth.Principal;
import in.jolt.db.Migrations;
import in.jolt.test.JoltTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end verification of Jolt v0.5.0 agentic developer experience features inside
 * bookmyshow-jolt: Plan & Apply on cancellations, durable SQLite-backed AsyncAction report exports,
 * zero-drift TypeScript + app-llms.txt emission, capability scopes, sealed outcomes, and namespaced
 * feature migrations.
 */
class AgenticDxTest {

    @RegisterExtension final SliceKit kit = WebApp.boot();

    private final long show = WebApp.show(kit);

    private String holdAndConfirmBooking(String token, String... seats) {
        String holdId =
                (String)
                        kit.http()
                                .post("/api/holds")
                                .header("Authorization", SliceKit.bearer(token))
                                .header("Idempotency-Key", kit.key())
                                .json(Map.of("showId", show, "seats", List.of(seats)))
                                .expect(201)
                                .jsonField("id");
        String bookingId =
                (String)
                        kit.http()
                                .post("/api/bookings")
                                .header("Authorization", SliceKit.bearer(token))
                                .header("Idempotency-Key", kit.key())
                                .json(Map.of("holdId", holdId))
                                .expect(201)
                                .jsonField("id");
        String paymentId =
                (String)
                        kit.http()
                                .post("/api/bookings/" + bookingId + "/checkout")
                                .header("Authorization", SliceKit.bearer(token))
                                .header("Idempotency-Key", kit.key())
                                .expect(201)
                                .jsonField("paymentId");
        kit.db()
                .inTransaction(
                        tx -> {
                            tx.update(
                                    "UPDATE payment SET status = 'SUCCEEDED' WHERE id = ?",
                                    paymentId);
                            tx.update(
                                    "UPDATE booking SET status = 'CONFIRMED', version = version + 1"
                                            + " WHERE id = ?",
                                    bookingId);
                            tx.update(
                                    "UPDATE seat_lock SET state = 'BOOKED', expires_at = NULL"
                                            + " WHERE booking_id = ?",
                                    bookingId);
                            return null;
                        });
        return bookingId;
    }

    @Test
    void bookingCancelSupportsPlanPreviewAndSingleUseConfirmToken() {
        String ada = kit.audience("ada@example.com");
        String bookingId = holdAndConfirmBooking(ada, "A3");
        String cancelPath = "/api/bookings/" + bookingId + "/cancel";

        var plan =
                kit.http()
                        .post(cancelPath)
                        .header("Authorization", SliceKit.bearer(ada))
                        .header("Idempotency-Key", kit.key())
                        .header("Prefer", "dry-run")
                        .expect(200)
                        .jsonEquals("dryRun", true)
                        .jsonEquals("previewStatus", 200)
                        .jsonEquals("preview.status", "REFUNDED");

        String confirmToken = (String) plan.jsonField("confirmToken");
        assertNotNull(confirmToken);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> effects = (List<Map<String, Object>>) plan.jsonField("effects");
        assertTrue(effects.stream().anyMatch(e -> "gateway_refund".equals(e.get("kind"))));
        assertTrue(effects.stream().anyMatch(e -> "seat_release".equals(e.get("kind"))));

        // Dry-run rolled back cleanly: booking stays CONFIRMED and gateway had zero refunds.
        assertTrue(kit.gateway().refunds.isEmpty());
        kit.http()
                .get("/api/bookings/" + bookingId)
                .header("Authorization", SliceKit.bearer(ada))
                .expect(200)
                .jsonEquals("status", "CONFIRMED");

        // Tampered token is rejected without consuming the issued plan.
        kit.http()
                .post(cancelPath)
                .header("Authorization", SliceKit.bearer(ada))
                .header("Idempotency-Key", kit.key())
                .header("X-Confirm-Token", confirmToken + "tamper")
                .expect(422);

        // Apply with the signed token commits cancellation and triggers the refund once.
        kit.http()
                .post(cancelPath)
                .header("Authorization", SliceKit.bearer(ada))
                .header("Idempotency-Key", kit.key())
                .header("X-Confirm-Token", confirmToken)
                .expect(200)
                .jsonEquals("status", "REFUNDED");
        assertEquals(1, kit.gateway().refunds.size());

        // Single-use token replay is rejected with 409.
        kit.http()
                .post(cancelPath)
                .header("Authorization", SliceKit.bearer(ada))
                .header("Idempotency-Key", kit.key())
                .header("X-Confirm-Token", confirmToken)
                .expect(409);
    }

    @Test
    void adminShowCancelDryRunPreviewsRefundCountsWithoutMutatingDb() {
        String ada = kit.audience("ada@example.com");
        String admin = kit.admin();
        String bookingId = holdAndConfirmBooking(ada, "A2");
        String cancelShowPath = "/api/admin/shows/" + show + "/cancel";

        var plan =
                kit.http()
                        .post(cancelShowPath)
                        .header("Authorization", SliceKit.bearer(admin))
                        .header("Idempotency-Key", kit.key())
                        .header("Prefer", "dry-run")
                        .expect(200)
                        .jsonEquals("dryRun", true)
                        .jsonEquals("preview.refunded", 1)
                        .jsonEquals("preview.cancelled", 0);

        String token = (String) plan.jsonField("confirmToken");
        assertNotNull(token);
        assertTrue(kit.gateway().refunds.isEmpty());

        kit.http().get("/api/shows/" + show).expect(200).jsonEquals("status", "SCHEDULED");
        kit.http()
                .get("/api/bookings/" + bookingId)
                .header("Authorization", SliceKit.bearer(ada))
                .expect(200)
                .jsonEquals("status", "CONFIRMED");

        kit.http()
                .post(cancelShowPath)
                .header("Authorization", SliceKit.bearer(admin))
                .header("Idempotency-Key", kit.key())
                .header("X-Confirm-Token", token)
                .expect(200)
                .jsonEquals("refunded", 1);

        assertEquals(1, kit.gateway().refunds.size());
        kit.http().get("/api/shows/" + show).expect(200).jsonEquals("status", "CANCELLED");
        kit.http()
                .get("/api/bookings/" + bookingId)
                .header("Authorization", SliceKit.bearer(ada))
                .expect(200)
                .jsonEquals("status", "REFUNDED");
    }

    @Test
    void adminReportExportActionPersistsStepsAndStreamsSseProgress() {
        String admin = kit.admin();
        String audience = kit.audience("ada@example.com");

        kit.http()
                .post("/api/admin/reports/export")
                .header("Authorization", SliceKit.bearer(audience))
                .expect(403);

        var accepted =
                kit.http()
                        .post("/api/admin/reports/export")
                        .header("Authorization", SliceKit.bearer(admin))
                        .expect(202)
                        .jsonEquals("status", "running");

        String href = (String) accepted.jsonField("href");
        String actionId = (String) accepted.jsonField("id");
        assertNotNull(href);

        var done =
                kit.http()
                        .get(href + "?wait=5")
                        .header("Authorization", SliceKit.bearer(admin))
                        .expect(200)
                        .jsonEquals("status", "done")
                        .jsonEquals("percent", 100);

        assertEquals(List.of("stats", "shows"), done.jsonField("steps"));
        assertNotNull(done.jsonField("result.totalShows"));

        // Verify SQLite DbActionStore persisted the action and step checkpoints.
        int stepCount =
                kit.testDb()
                        .joltDb()
                        .queryOne(
                                "SELECT count(*) FROM jolt_action_steps WHERE action_id = ?",
                                rs -> rs.getInt(1),
                                actionId)
                        .orElse(0);
        assertEquals(2, stepCount);

        var sse =
                kit.http()
                        .get(href + "/events")
                        .header("Authorization", SliceKit.bearer(admin))
                        .expect(200);
        assertFalse(sse.events().isEmpty());
        assertEquals("done", sse.events().getLast().name());
    }

    @Test
    void contractsEmitZeroDriftTypeScriptClientAndAgentMap() throws IOException {
        kit.app().exposeAgentMap("BookMyShow Jolt API");

        String llms = Contracts.llmsTxt(kit.app(), "BookMyShow Jolt API");
        assertTrue(llms.contains("# BookMyShow Jolt API"));
        assertTrue(llms.contains("/api/bookings/:id/cancel") && llms.contains("[previewable]"));
        assertTrue(llms.contains("/api/admin/reports/export"));
        assertTrue(llms.contains("CancelShowResult"));

        var wellKnown = kit.http().get("/.well-known/llms.txt").expect(200);
        assertEquals(llms, wellKnown.text());

        String ts = Contracts.typescript(kit.app());
        assertTrue(ts.contains("export function createClient"));
        assertTrue(ts.contains("export interface CancelShowResult"));

        Path tsPath = Path.of("web/src/api/jolt-client.gen.ts");
        Path llmsPath = Path.of("docs/app-llms.txt");
        Contracts.write(kit.app(), tsPath, llmsPath);
        assertFalse(Contracts.write(kit.app(), tsPath, llmsPath));
        String writtenLlms = Files.readString(llmsPath);
        assertTrue(writtenLlms.contains("/api/bookings/:id/cancel [out:Booking] [previewable]"));
        assertTrue(writtenLlms.contains("CancelShowResult"));
    }

    sealed interface PromoOutcome permits PromoApplied, PromoExhausted {}

    record PromoApplied(String code, int discountPercent) implements PromoOutcome {}

    record PromoExhausted(String reason) implements PromoOutcome {}

    @Test
    void capabilityScopesSealedOutcomesAndNamespacedMigrationsWorkAlongsideBms(@TempDir Path dir)
            throws IOException {
        JwtAuth jwt = JwtAuth.hs256(SliceKit.SECRET);
        OutcomeMap<PromoOutcome> outcomes =
                OutcomeMap.of(PromoOutcome.class)
                        .on(PromoApplied.class, 200)
                        .on(PromoExhausted.class, 409)
                        .build();

        App scopedApp = Jolt.create(JoltConfig.defaults().problemJson(true));
        scopedApp.scoped(
                "/api/loyalty",
                jwt.roleCapability("ADMIN"),
                r ->
                        r.post(
                                "/redeem/:code",
                                outcomes,
                                (Principal p, in.jolt.Params params) ->
                                        "FREE100".equals(params.param("code"))
                                                ? new PromoExhausted("Coupon exhausted")
                                                : new PromoApplied(params.param("code"), 10)));

        JoltTest client = JoltTest.of(scopedApp);
        String userToken =
                jwt.sign("42", Map.of("roles", List.of("AUDIENCE")), Duration.ofMinutes(5));
        String adminToken = jwt.sign("1", Map.of("roles", List.of("ADMIN")), Duration.ofMinutes(5));

        client.post("/api/loyalty/redeem/WELCOME10")
                .header("Authorization", SliceKit.bearer(userToken))
                .expect(403);
        client.post("/api/loyalty/redeem/WELCOME10")
                .header("Authorization", SliceKit.bearer(adminToken))
                .expect(200)
                .jsonEquals("discountPercent", 10);
        client.post("/api/loyalty/redeem/FREE100")
                .header("Authorization", SliceKit.bearer(adminToken))
                .expect(409)
                .jsonEquals("reason", "Coupon exhausted");

        // Namespaced migrations for a new vertical slice run independently of BMS's V1..V6 schema.
        Files.writeString(
                dir.resolve("V1__loyalty_points.sql"),
                "CREATE TABLE loyalty_points (user_id INTEGER PRIMARY KEY, points INTEGER NOT NULL);");
        var applied = Migrations.runNamespace(kit.testDb().joltDb(), "loyalty", dir);
        assertEquals(1, applied.size());
        assertEquals(1L, applied.get(0).version());
    }
}
