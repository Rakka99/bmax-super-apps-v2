# BMAX Super Apps — Phase 4 Offline-First Sync

Implemented:
- Durable Room outbox for VISIT and PDIL operations.
- WorkManager network-constrained background synchronization with exponential backoff.
- Idempotent server RPCs for field visits and PDIL submissions.
- Offline operations remain locally visible until server acknowledgement.
- Failed operations retain retry count and error text instead of being silently marked synced.
- App startup schedules a sync pass, so queued work can recover after process restart.
- Electricity payment remains server-authoritative; it is not falsely marked paid while offline.
- Payment billing lookup now targets the requested billing period rather than arbitrarily selecting the latest bill.

Production note: payment creation requires an online connection because a payment cannot safely be committed offline without a provider/payment settlement contract.
