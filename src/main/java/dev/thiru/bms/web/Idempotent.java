package dev.thiru.bms.web;

import in.jolt.HttpException;
import in.jolt.Idempotency;
import in.jolt.IdempotencyStore;
import in.jolt.Middleware;
import in.jolt.PlanApply;

/**
 * Required {@code Idempotency-Key} on state-changing POSTs (SPEC 5.7) through Jolt's {@link
 * Idempotency}, scoped to the verified user (route middleware after the RBAC gate).
 *
 * <p>Jolt's refusals (400, 409, 422, 503) are {@link HttpException}s, so they already leave as
 * problem+json with {@code Retry-After} and the request id. A plain {@code HttpException} has no
 * {@code code}, and SPEC 7 names {@code IDEMPOTENCY} for these (SERVICE_UNAVAILABLE for 503), so a
 * refusal raised by the key check itself is re-thrown with that code. A failure of the handler
 * passes through untouched.
 */
final class Idempotent {

    private Idempotent() {}

    static Middleware required(IdempotencyStore store) {
        Idempotency keys = Idempotency.keys().store(store).required();
        return (req, res, next) -> {
            if (PlanApply.of(req).isDryRun()) {
                next.run();
                return;
            }
            boolean[] ran = {false};
            try {
                keys.handle(
                        req,
                        res,
                        () -> {
                            ran[0] = true;
                            next.run();
                        });
            } catch (HttpException refusal) {
                if (ran[0]) {
                    throw refusal;
                }
                int status = refusal.status();
                throw new ApiException(
                        status,
                        status == 503 ? "SERVICE_UNAVAILABLE" : "IDEMPOTENCY",
                        refusal.getMessage());
            }
        };
    }
}
