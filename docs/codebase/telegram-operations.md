# Telegram operations messaging

[Index](INDEX.md) - [Design](../superpowers/specs/2026-12-13-telegram-operations-design.md) - [Plan](../superpowers/plans/2026-12-13-telegram-operations.md)

In progress, unreleased. Reviewed baseline `7a6de6fb9f0bf89314b2efe93958decf6904abf7`; branch feat/telegram-operations. User selected the official Telegram bot, permitted group sending, scheduled individuals and automatic completion-date alerts. Bot not created; prepare setup instructions. Serving application remains f1494542. Primary settings are excluded.

Intended flows: OSA verifies configured bot and registers/maps destinations; permitted Operators send/schedule text and manage own work; users enroll with a one-use Start link; existing Scheduler consumes registration updates and sends due work; the current date producer/relay feeds an independent Telegram ledger. No Telegram delivery is configured or verified. Add source traces and observed checks after each subsystem.

Remaining: provider/authority, durable ledger/registration/worker, date consumer, portal/contracts, checks/review, dev rollout and hosted synthetic evidence. Actual bot and live destination remain external.

## Provider protocol and current authority (Task1)

`TelegramConfiguration` keeps the bot token server-only, fingerprints its configured value, defaults live admission false and rejects JDK HTTP wire logging. `TelegramBotClient` uses the fixed official host through uninstrumented bounded Java HTTP: no redirects, one POST per submission, strict JSON and256KiB/deadline bounds. Accepted replies must match both bot and exact chat; rate429 uses bounded retry_after; known auth/destination rejection stays distinct; malformed/contradictory/server failures are UNKNOWN. Acceptance is not delivery/read. `identity`, `hasNoWebhook`, `updates` and `isGroupAdmin` support onboarding without enabling sends. Positive one-second polling and a maximum10 updates are explicit.

`TelegramIdentityClient.allowed` calls only Identity's `/internal/operator-directory/telegram-authority`, with a cached audience-bound signed Platform ID token and no forwarded principal/shared service token. It validates echoed user/role/permission and boolean authority. Missing or mismatched evidence fails closed. `TelegramAuthorityRepository.allowed` reads current non-deleted primary role, active/nonrevoked/in-window assignment, proper school/platform scope and explicit permission. Identity V17 grants read/send to OPERATIONS and read/send/manage to OSA. PrimaryRolePolicy denies other primary roles, including Superadmin. Item-only logins obtain Telegram codes from the current role grant; revocation is not overridden by a fixed list.

All five shared MachineCallerFilter registries contain the exact Platform-only authority route; the authorization audit declares its signed boundary. Deployment source declares the Identity allowlist/Platform URL and only the additional Platform-to-Identity invoker edge. These are unshipped source changes, not observed cloud configuration.

Observed: original Platform20 and Identity27 baselines passed. New protocol/authority tests first failed on missing implementations; the Identity behavioral RED had4 assertion failures. Bot+peer+baseline selection34 passed. Identity broader selection57 passed, including current permission revocation at item-only login. A test initially attempted a scope the existing database trigger forbids; it now verifies that trigger under a savepoint. A new grant-revocation test initially leaked shared permission deletions; making that test transactional restored isolation, and57 passed. Guard parity and service-authorization audits passed. Durable queue/registration/date consumer/portal/release remain pending.
