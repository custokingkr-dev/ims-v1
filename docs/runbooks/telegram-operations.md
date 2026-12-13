# Telegram bot setup and operations

[Feature trace](../codebase/telegram-operations.md) · [Design](../superpowers/specs/2026-12-13-telegram-operations-design.md)

The implementation is deployed to dev as `80d57ef7` ([PR #445](https://github.com/custokingkr-dev/ims-v1/pull/445)); [release and hosted evidence](../codebase/deployment-evidence.md#telegram-operations-messaging-in-dev) records its verification scope. No company bot, token or live destination has been supplied. Telegram and WhatsApp remain **DISABLED**. The bot speaks as the company; portal history identifies the staff member who queued a message. Complete the setup below before any real enrollment or designated live test.

## Create the company bot

1. In Telegram, open the verified **@BotFather**, send `/newbot`, and choose the company display name and an available username ending in `bot`. Create a separate bot for each environment; do not reuse an existing integration's bot.
2. Keep the token in your password manager/approved secret store. Share only the public `@username` in chat. Never paste the token into this portal, source files, issue descriptions, screenshots or chat. Telegram API URLs contain the token, so do not test it in a browser or put those URLs in logs.
3. Keep BotFather group privacy enabled. Allow the bot to join groups. It needs permission to send text, not group administrator privileges. A person adding it through the portal's link must be a group administrator.
4. Optional BotFather `/setcommands`: `start - Connect an invited destination` and `stop - Stop personal notifications`. Commands do not grant portal access.

See the [official bot creation guide](https://core.telegram.org/bots/tutorial#obtain-your-bot-token) and [deep-link guide](https://core.telegram.org/bots/features#deep-linking). The application uses the official Bot API; no Meta account or WhatsApp phone session is involved.

## Secure server configuration

An infrastructure maintainer stores the token in an environment-specific Secret Manager secret and gives only the Platform runtime service account access to that secret. Bind a **pinned secret version** to `TELEGRAM_BOT_TOKEN` on Platform. Do not add a reference to an uncreated secret to the deployed manifest. Review the repository's runtime secret matrix and deployment evidence checks when adding that binding; the application intentionally starts without the optional token.

Keep `TELEGRAM_LIVE_ADMISSION=false` initially. Platform also needs the configured Identity origin (`IDENTITY_URL`) and audience-bound Cloud Run authentication, plus the narrowly scoped Platform → Identity `run.invoker` edge. Identity's `TELEGRAM_AUTHORITY_CALLER_SERVICE_ACCOUNTS` permits only the Platform service account. The source declarations do not prove the edge is applied in a hosted environment.

The integration uses the existing database and Scheduler. Do not install another poller or webhook for this bot. No new public webhook is required. Verification rejects bots with an existing webhook; it never deletes another integration's configuration. Do not enable JDK HTTP wire logging, an HTTP tracing agent that records full provider URLs, or proxy logs containing the token.

## Connect destinations and rehearse

1. An Operator Superadmin opens **Telegram**, reviews readiness and verifies the configured bot. Verification calls `getMe` and checks there is no existing webhook. Rotating the token/bot disables the previous activation.
2. For a person, issue a private invitation; that person opens the link and presses **Start**. An Operator can link only their own staff identity. Operator Superadmin can invite a school contact or another recipient. Invitations expire after 30 minutes and work once. Treat the link as a bearer invitation and send it only to the intended recipient.
3. For a group, Operator Superadmin issues an **Add to group** invitation. A group administrator opens it, chooses the existing group and confirms adding the bot. Use **Sync registrations** or wait for the existing Scheduler. Map the registered group to its school/vendor label and explicitly grant the relevant Operator account IDs.
4. Select **DRY_RUN**. A newly queued message should reach **Dry run**, with zero `sendMessage` attempts. Check the recipient, message, staff attribution and India-time schedule. A dry run cannot later become a live send.

A private `/stop`, bot removal from a group, access revocation or contact replacement suppresses old queued bindings. Re-enrollment uses a new invitation. Registering a new contact never adds that person to an old order-date event.

## Live activation and honest status

Real contact needs an explicitly designated, authorized test group/person. After secure setup and the rehearsal, an infrastructure maintainer deploys the reviewed `TELEGRAM_LIVE_ADMISSION=true` gate. Operator Superadmin then explicitly chooses **LIVE** with a reviewed daily attempt limit (default 100). Telegram's normal Bot API sends do not need paid broadcast mode; the integration does not request paid broadcasts. Existing hosting/database/network usage still applies. Check [Telegram's current limits](https://core.telegram.org/bots/faq#my-bot-is-hitting-limits-how-do-i-avoid-this) before changing throughput.

Create a new test message after activation. **Sent to Telegram** means the Bot API accepted the exact bot/chat/message. It does not prove delivery or reading. **Needs review / UNKNOWN** may already have been accepted: investigate; do not blindly resend. Known rate-limit rejection waits for `retry_after`; retries are bounded. Known authentication rejection disables the activation; known destination rejection deactivates that destination.

Drafts and unsubmitted schedules can be edited/cancelled using their current version. Refresh on conflict. Changes made while disabled, dry-run work and previous-activation work never silently become live on activation. Fix and explicitly reschedule reviewed work. Switch mode to **DISABLED** to pause new submissions; a submission already reserved may complete.

Automatic submission is allowed at most **15 minutes after the intended time**, as approved by the user. Later work pauses for review. A delayed order-date handoff retains the original change time; its arrival cannot refresh the deadline. Review and explicitly reschedule a paused manual message, or create a reviewed new message for an old automatic alert. Fixed automatic event facts are not rewritten. Removing deployment live admission also pauses queued live work; restoring the gate does not replay it.

## Remaining external verification

Bot creation, managed-secret binding, actual Start/group registration, and designated live acceptance cannot be verified until the company bot exists. Local synthetic protocol/queue tests and hosted off-mode checks do not establish real Telegram delivery.
