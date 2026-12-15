# Telegram bot setup and operations

[Feature trace](../codebase/telegram-operations.md) · [Design](../superpowers/specs/2026-12-13-telegram-operations-design.md)

The original Telegram release was `80d57ef7` ([PR #445](https://github.com/custokingkr-dev/ims-v1/pull/445)); self-service setup followed in `95bc25ee`. Dev now has a configured live bot and the registered **Internal Ops Team** group. The [15 December dev completion evidence](../codebase/deployment-evidence.md#telegram-dev-completion-and-preview-readiness) records one authorized automatic provider acceptance and a real-midnight synthetic DRY_RUN check. Test rules are disabled afterward; this does not activate business-wide automation. Read current portal settings before acting. Production remains held and needs separate provisioning/release authorization. The bot speaks as the company; portal history identifies the staff member who queued a message.

## Create the company bot

1. In Telegram, open the verified **@BotFather**, send `/newbot`, and choose the company display name and an available username ending in `bot`. Create a separate bot for each environment; do not reuse an existing integration's bot.
2. Keep the token in your password manager. An **Operator Superadmin** connects it through the portal's write-only **Bot token** password field. Share only the public `@username` in chat. Keep the token out of source files, issue descriptions, screenshots and chat. Telegram API URLs contain the token, so do not test it in a browser or put those URLs in logs.
3. Keep BotFather group privacy enabled. Allow the bot to join groups. It needs permission to send text, not group administrator privileges. A person adding it through the portal's link must be a group administrator.
4. Optional BotFather `/setcommands`: `start - Connect an invited destination` and `stop - Stop personal notifications`. Commands do not grant portal access.

See the [official bot creation guide](https://core.telegram.org/bots/tutorial#obtain-your-bot-token) and [deep-link guide](https://core.telegram.org/bots/features#deep-linking). The application uses the official Bot API; no Meta account or WhatsApp phone session is involved.

## One-time secure infrastructure provisioning

Provision the environment's dedicated empty Secret Manager secret and its narrowly scoped IAM once, using `infra/terraform/cicd/telegram_setup.tf`. The Platform runtime gets only `secretmanager.versions.add` and `secretmanager.versions.access` on that one secret. It receives no secret administration, listing, deletion or access to unrelated secrets. Terraform stores no bot token or token version. Dev infrastructure is applied and read back in the linked release evidence; production remains unprovisioned by this change. After a fast image-only dev release, explicitly apply newly introduced runtime environment settings: target reconciliation alone does not change an existing Cloud Run revision.

Set `TELEGRAM_MANAGED_SECRET` to the exact canonical numeric resource from the Terraform `telegram_managed_secret_resources` output, for example `projects/1087017280590/secrets/telegram-bot-dev`. Project IDs are rejected because Secret Manager replies use the canonical project number. The application stores only a pinned numeric version reference and a token fingerprint in its owner database. It never stores the plaintext token there or returns it in a settings response. An old fixed `TELEGRAM_BOT_TOKEN` binding remains compatible until the Operator Superadmin connects or disconnects a bot; disconnect never falls back to that token.

The shared manifest defaults this resource to empty. Dev/prod targets supply their own numeric environment resource; unprovisioned stage explicitly supplies empty, so it cannot inherit the dev secret. Stage remains unavailable in the deployment target renderer until its complete infrastructure/security contract is reviewed.

Normal provisioning sets `TELEGRAM_LIVE_ADMISSION=true`; the database still defaults to **DISABLED**, and only Operator Superadmin chooses a sending mode. `false` is an optional infrastructure emergency kill switch and appears as a blocking readiness message. Platform also needs the configured Identity origin (`IDENTITY_URL`) and audience-bound Cloud Run authentication, plus the narrowly scoped Platform → Identity `run.invoker` edge. Identity's `TELEGRAM_AUTHORITY_CALLER_SERVICE_ACCOUNTS` permits only the Platform service account. Source declarations do not prove hosted infrastructure is provisioned.

The integration uses the existing database and Scheduler. Do not install another poller or webhook for this bot. No new public webhook is required. Verification rejects bots with an existing webhook; it never deletes another integration's configuration. Do not enable JDK HTTP wire logging, an HTTP tracing agent that records full provider URLs, or proxy logs containing the token.

## Connect destinations and rehearse

1. An Operator Superadmin opens **Telegram → Bot setup**, enters the BotFather token and chooses **Connect bot**. The portal verifies `getMe` and checks there is no existing webhook, then saves the token in the managed secret store. The input clears before submission and the token is never shown again. Ordinary Operators and Superadmin cannot configure it, including with a forged manage permission. Later rotations use **Replace bot** without a maintainer or deployment. Connecting/replacing always leaves sending **DISABLED**. **Disconnect bot** disables sending and removes the active binding; it does not revoke the token at Telegram or destroy old managed-secret versions. Use BotFather to revoke a compromised token.
   If a save response is lost or a version conflicts, choose **Refresh bot setup**, review the returned public bot identity and mode, then explicitly enter a token again only if another change is needed. The portal never silently retries a credential save. A failed compare-and-set can leave an unused Secret Manager version; only the exact database-pinned version can be used.
2. For a person, issue a private invitation; that person opens the link and presses **Start**. An Operator can link only their own staff identity. Operator Superadmin can invite a school contact or another recipient. Invitations expire after 30 minutes and work once. Treat the link as a bearer invitation and send it only to the intended recipient.
3. For a group, Operator Superadmin issues an **Add to group** invitation. A group administrator opens it, chooses the existing group and confirms adding the bot. Use **Sync registrations** or wait for the existing Scheduler. Map the registered group to its school/vendor label and explicitly grant the relevant Operator account IDs.
4. Select **DRY_RUN**. A newly queued message should reach **Dry run**, with zero `sendMessage` attempts. Check the recipient, message, staff attribution and India-time schedule. A dry run cannot later become a live send.

A private `/stop`, bot removal from a group, access revocation or contact replacement suppresses old queued bindings. Re-enrollment uses a new invitation. Registering a new contact never adds that person to an old order-date event.

## Live activation and honest status

Real contact needs an explicitly designated, authorized test group/person. After bot setup and rehearsal, Operator Superadmin explicitly chooses **LIVE** with a reviewed daily attempt limit (default 100, bounded from 1 to 10,000). No per-bot maintainer action or activation deployment is needed after common infrastructure is provisioned. If the emergency kill switch blocks live sending, readiness explains that deployment admission is disabled. Telegram's normal Bot API sends do not need paid broadcast mode; the integration does not request paid broadcasts. Existing hosting/database/network usage still applies. Check [Telegram's current limits](https://core.telegram.org/bots/faq#my-bot-is-hitting-limits-how-do-i-avoid-this) before changing throughput.

Create a new test message after activation. **Sent to Telegram** means the Bot API accepted the exact bot/chat/message. It does not prove delivery or reading. **Needs review / UNKNOWN** may already have been accepted: investigate; do not blindly resend. Known rate-limit rejection waits for `retry_after`; retries are bounded. Known authentication rejection disables the activation; known destination rejection deactivates that destination.

Drafts and unsubmitted schedules can be edited/cancelled using their current version. Refresh on conflict. Changes made while disabled, dry-run work and previous-activation work never silently become live on activation. Fix and explicitly reschedule reviewed work. Switch mode to **DISABLED** to pause new submissions; a submission already reserved may complete.

Automatic submission is allowed at most **15 minutes after the intended time**, as approved by the user. Later work pauses for review. A delayed order-date handoff retains the original change time; its arrival cannot refresh the deadline. Review and explicitly reschedule a paused manual message, or create a reviewed new message for an old automatic alert. Fixed automatic event facts are not rewritten. Removing deployment live admission also pauses queued live work; restoring the gate does not replay it.

## Configure order automation rules

Operator Superadmin opens **Telegram → Automations / Scheduler → Create automation**. Select Operations image upload (upload number4 includes successful replacements), Estimated Completion overdue, Order placed or Order completed. Select explicit categories/schools, current order roles and/or fixed enrolled destinations, then write the plain-text message and delay. Blank category/school selections mean all; use synthetic filters for dev acceptance. Save disabled first, preview an order, then edit the saved version to enable Dry run. A missing reporting snapshot shows a syncing message: check the ID and retry shortly; the draft remains editable. Preview sends nothing.

After reviewing Dry run history, an authorized Operator Superadmin can explicitly select Live and acknowledge the recipients/template/version. Global verified Live admission must also be ready. Rule history shows immutable versions, occurrences and per-message attempts. Changes stop unsubmitted old-version work; they do not recall in-flight submissions or replay history. Disable the test rule afterward. See the [execution trace](../codebase/design-history-telegram-automations.md#telegram-rule-creation-to-delivery) for eligibility, retries and the15-minute lateness boundary.

## Verification limits

Dev setup, real group enrollment, one designated automatic provider acceptance and actual synthetic midnight processing are observed. Provider acceptance does not establish delivery or reading. A real provider outage/lateness recovery and provider-side Stop/removal remain unexercised hosted scenarios; protocol tests cover these paths. Other environments still need their own provisioning and release. Operator Superadmin owns connection, rotation, disconnection and activation in the portal.
