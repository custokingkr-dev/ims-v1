# Using Telegram in the portal

The video demonstrates the actual portal with synthetic data and Dry run; it sends no real Telegram messages. Dev has since connected its company bot and Internal Ops Team group. [Current dev completion evidence](../codebase/deployment-evidence.md#telegram-dev-completion-and-preview-readiness) records a separate authorized live automatic test and actual synthetic midnight check. The video predates Automations / Scheduler; use the steps below for those newer controls. Production remains held.

[Watch the narrated video](../../artifacts/tutorials/telegram-operations/telegram-portal-tutorial.mp4) (4 minutes 40 seconds, 8.6 MB) · [Player with chapter buttons](../../artifacts/tutorials/telegram-operations/index.html) · [Captions](../../artifacts/tutorials/telegram-operations/telegram-portal-tutorial.vtt) · [Transcript](../../artifacts/tutorials/telegram-operations/transcript.md). Media files are saved in this workspace's ignored `artifacts/tutorials/telegram-operations/` directory; share that complete folder for the player. They are not versioned source files.

[Technical trace](../codebase/workflow-display-telegram-setup.md) · [Complete setup runbook](../runbooks/telegram-operations.md).

| Time | Topic |
| --- | --- |
| 00:19 | Find Telegram and understand the roles |
| 00:44 | Operator Superadmin connects the bot |
| 01:11 | Connect an existing group |
| 01:38 | Register and grant Operator access |
| 02:00 | Connect a person |
| 02:24 | Send a group update |
| 02:49 | Schedule a personal message in India time |
| 03:15 | Read history and handle uncertain results |
| 03:43 | Review automatic order date alerts |
| 04:11 | Rehearse, rotate or disconnect |

## Operator Superadmin: setup once

1. Create the company bot in Telegram's verified [@BotFather](https://t.me/BotFather) using `/newbot`. Use a separate bot for each environment. Keep its token private.
2. Sign in as **Operator Superadmin**, select **Telegram → Bot setup**, paste the token into **Bot token**, and select **Connect bot**. The token clears and is never shown again. Connection verifies the bot and leaves sending disabled.
3. Choose **Dry run**, review **Daily attempt limit** (default 100), and select **Save delivery settings**. A dry run rehearses requests without sending messages.
4. Open **Destinations → Connect a destination**. For a group, enter its name, optionally select its school/vendor, and create an invitation. A group administrator opens the link in Telegram, chooses the existing group and adds the company bot. Back in the portal, use **Sync registrations** or wait for scheduled sync. Edit the destination to grant the appropriate Operators access.
5. For an individual, select **School contact**, **Staff member** or **Other person** and issue the matching invitation. That person opens it and presses **Start**. An Operator can enroll their own account with **Connect my Telegram**. A phone number alone is not an enrolled destination. Links expire after 30 minutes and work once.

Operator Superadmin manages bot replacement/disconnection, delivery mode, daily limits, destinations and access. Ordinary Operators send only to permitted targets. Superadmin is a separate role and cannot configure Telegram. Bot creation takes place in BotFather; the portal connects the created bot. One-time secret/IAM provisioning belongs to deployment infrastructure and stores no bot token in source or Terraform.

## Send a group update or schedule a personal message

1. Select **Telegram → Messages**, choose the registered recipient and enter the message.
2. Use **Save draft** to keep it, or **Queue dry run** to rehearse. Once Operator Superadmin deliberately enables Live, the immediate action is **Send now**.
3. To schedule, check **Schedule for later** and enter **Send at (India time)**. Review the target and intended time, submit and check **Scheduled** in history. The time uses Asia/Kolkata even when the browser is elsewhere.
4. Drafts and eligible scheduled work can be edited or cancelled. A message more than 15 minutes late pauses for review. If submission confirmation is lost, use **Retry pending request**, which preserves the request identity.

**Sent to Telegram** means the provider accepted the submission; it does not prove delivery or reading. **Needs review** means acceptance may be unknown: check before creating a replacement. Disabled work, dry runs and messages from old activations do not silently become live later.

## Automatic completion-date alerts

Open **Order workflows → an order → School & vendor → Telegram date alerts**. History shows saved old/new dates, recorded mode, fixed eligible recipients and their states. Recipients are the enrolled school contact, assigned Operator and Operator Superadmins. Later registration does not enroll someone into an old event.

Estimated completion uses the order's required date first. Without one, it uses original placement plus the full applicable SLA path. Planning/revised-date edits do not change this tile. An SLA edit that changes an open order's SLA-based calendar estimate creates an automatic date alert; an order with a required date keeps that date. This demonstration uses a synthetic historical event, not observed live delivery.

## Configure automatic messages

As Operator Superadmin, open **Telegram → Automations / Scheduler → Create automation**. Choose a trigger: Operations image upload (set upload number4, then under **Count images** choose each Sub Item or the whole order), Estimated Completion overdue, Order placed or Order completed. Pick categories/schools and enrolled recipients, enter the message and delay, then save disabled. Preview an existing order without sending. If order data is still syncing, check the ID and retry shortly; your draft stays editable.

Edit the saved rule to enable Dry run, cause a future matching event and inspect **History**. The fourth successful Operations image upload includes replacements; retries and unchanged files do not count twice. Counting for each Sub Item sends one message per Sub Item, and only for designs uploaded under a Sub Item: shared order artwork is not included. An overdue event follows the displayed completion date at the order's next local midnight. To send live, review the recipients/template and explicitly choose Live on a verified live bot. Current dev acceptance is limited to synthetic orders; the temporary test rules are disabled afterward. [Full setup and activation runbook](../runbooks/telegram-operations.md#configure-order-automation-rules).

## Rotate or stop the bot

Use **Bot setup → Replace bot** with a new BotFather token, or **Disconnect bot**. Both stop the active sending configuration. A lost connection response requires **Refresh bot setup** and review before another write. Disconnect does not revoke the token at Telegram; use BotFather for revocation. See the runbook before real enrollment or a designated live test.
