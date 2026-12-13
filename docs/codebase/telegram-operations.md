# Telegram operations messaging

[Index](INDEX.md) - [Design](../superpowers/specs/2026-12-13-telegram-operations-design.md) - [Plan](../superpowers/plans/2026-12-13-telegram-operations.md)

In progress, unreleased. Reviewed baseline `7a6de6fb9f0bf89314b2efe93958decf6904abf7`; branch feat/telegram-operations. User selected the official Telegram bot, permitted group sending, scheduled individuals and automatic completion-date alerts. Bot not created; prepare setup instructions. Serving application remains f1494542. Primary settings are excluded.

Intended flows: OSA verifies configured bot and registers/maps destinations; permitted Operators send/schedule text and manage own work; users enroll with a one-use Start link; existing Scheduler consumes registration updates and sends due work; the current date producer/relay feeds an independent Telegram ledger. No Telegram delivery is configured or verified. Add source traces and observed checks after each subsystem.

Remaining: provider/authority, durable ledger/registration/worker, date consumer, portal/contracts, checks/review, dev rollout and hosted synthetic evidence. Actual bot and live destination remain external.
