# Telegram operations messaging design

The user selected the official Telegram bot approach and explicitly included group messages, scheduled individual messages and automatic completion-date changes. They have not created the bot; prepare setup instructions. Reviewed baseline `7a6de6fb9f0bf89314b2efe93958decf6904abf7`. Existing dev-only publication and synthetic/off-mode acceptance authorization persists. Preserve primary settings and unrelated worktrees.

## Product and ownership

- A company bot sends messages. Operator Superadmin (OSA) manages readiness, modes, registered destinations and explicit Operator access. Operators see permitted destinations and their own drafts, schedules and history. Superadmin and school roles gain no Telegram administration or sending.
- Add Telegram navigation for OPERATIONS and OSA using existing design tokens. Groups map to school/vendor labels. People enroll through expiring one-use Start links. Staff can link their own Telegram; OSA can invite a school contact or other recipient. Phone-number lookup is not used.
- One bot per environment. BotFather creates it; its token stays in a server-managed secret, outside browser/source/log/history/exception output. The portal verifies bot identity, shows its public username and issues registration links. Prepare secret binding and activation instructions; no token has been supplied.
- Text drafts, send now, schedule in India time, edit/cancel before submission and actor-attributed history. Acceptance means Sent to Telegram, not delivered/read. Disabled/missed schedules need explicit review/rescheduling; no burst replay on activation. Existing WhatsApp group links remain separate and live WhatsApp stays disabled.
- User clarified a15-minute maximum lateness window. Later work pauses for review; automatic alerts retain the original change time through delayed handoff/preparation. Restoring deployment admission does not replay paused live work.

## Reuse and transport

Platform owns Telegram settings, destinations/grants, registration links/cursor and the message/attempt ledger in `notification`. Reuse PostgreSQL and `/internal/async/drain`; no new always-on service or scheduler. Bounded positive-timeout getUpdates polling (timeout1, maximum10 updates) runs through that trigger and an OSA Sync action. No new anonymous callback endpoint. Verify getWebhookInfo has no existing webhook; never delete another integration's webhook. Deduplicate updates, commit the offset after processing and lease polling across revisions. Privacy mode stays enabled; retain registration/stop/membership facts rather than conversation histories.

The official HTTPS client fixes api.telegram.org, bounds response bytes/deadlines, disallows redirects and never automatically repeats an uncertain send. No Telegram SDK/dependency is needed. Verify getMe's current BotFullInfo shape (API10.5), and group registration authority through getChatAdministrators (getChatMember is only guaranteed for other users when the bot itself is an administrator). Links are hashed at rest, expiring, one-use and type/bot-bound. Private links cannot enroll groups. Stop/membership removal deactivates destinations and suppresses queued work.

Identity grants telegram:read/send to OPERATIONS and telegram:read/send/manage to OSA. A dedicated Platform-only signed internal authority check verifies queued actors against current assignments/permissions. Register its exact allowlist in the shared machine-caller guard and only the needed invoker edge. No Superadmin grants. Before reservation, recheck actor role/permission, destination/version and explicit access. Unavailable authority fails closed.

## Queue and failure rules

Browser commands have stable request UUIDs and canonical fingerprints. Equal retries return the existing message; changed payload with the same key conflicts. Edits/cancellation require expectedVersion. Claim/reserve use short SQL transactions; external HTTP runs outside them. Persist SUBMITTING before the provider POST. Lost responses, timeout, 5xx or contradictory responses become UNKNOWN/Needs review and never automatically replay. Known429 obeys retry_after with bounded attempts; auth rejection pauses delivery; destination rejection deactivates that target. Expired submission leases cannot create a fresh send.

At most10 messages per drain, with bot-wide and physical-chat rate reservations across instances: at least1s per person,3s per group and bounded global throughput. DefaultDISABLED; DRY_RUN never calls sendMessage. LIVE needs deployment admission, verified current token/bot and explicit OSA activation. Bind messages to bot/activation/destination versions. Disabled, dry-run and prior-activation work never silently becomes live.

## Date changes

Reuse the existing transactional displayed-date event and Operations relay. The signed Platform command ingests an independent, idempotent Telegram copy alongside its WhatsApp record. Failure keeps the producer retryable without duplicate sends. Telegram has its own modes, opt-in and history; WhatsApp phone/consent does not authorize Telegram.

Extend owner policy with explicit logical identity eligibility, independent of WhatsApp opt-in: school contact, assigned eligible Operator and active OSAs. Freeze logical recipients, then snapshot enrolled Telegram destination/version pairs once. Recheck current identity and exact mapping before every submission; never add new recipients to old events. Merge equal physical chats into one send with the fixed binding list. School Telegram contact is an explicit OSA-managed enrollment; replacing it invalidates old targets independently of the WhatsApp phone field. Show date history with the order and Telegram history. Preserve first-different-planning-date, no-op/stale/invalid-save semantics.

## Verification and limits

Real PostgreSQL owner/RLS/repair tests, bounded local HTTP provider/peer fixtures, role/queue/date tests, generated contracts and production-bundle desktop/mobile journeys. Hosted synthetic acceptance keeps live sending off. Actual bot creation, secret provisioning and a designated Telegram group/person test remain external until supplied/authorized. Text only; attachments and full chat-history reading are outside this implementation.

Official references checked13 December2026: [Bot API](https://core.telegram.org/bots/api), [deep linking](https://core.telegram.org/bots/features#deep-linking), [rates](https://core.telegram.org/bots/faq). Positive polling timeout is intentional: the API describes timeout0 short polling as testing-only.
