# Bulk outbound calling and prepaid settlement

**Status** Local implementation with the V17 migration. The first release accepts one published agent and an ordered list of destinations per batch. It uses PostgreSQL, Spring Data JPA, the existing Java dispatcher, the Python worker journal and the existing call history APIs.

## Local rollout

The Java switch `app.outbound.bulk-enabled` defaults to false. For the isolated test environment use `APP_OUTBOUND_BULK_ENABLED=true` with a mocked provider and a dedicated worker journal. The client checks `GET /api/v1/call-batches/enabled` for tenant visibility. The switch gates new submissions, resumes and scheduler admission. Existing calls retain their settlement path. The tenant and worker limits apply to direct calls when enabled.

The first implementation uses a global switch. The capacity row is initialized on first use from the trusted outbound route. The tenant lock, open hold check and partial unique index on admitted batch items enforce admission. The existing single-call tests allow multiple holds with the switch off, so the proposed unique index across all open holds is deferred. Check for old holds before rollout. Do not run mixed dispatcher versions.

The batch list supports pagination. The item endpoint returns the original order with per-call status and cost. The tenant calls `GET /call-batches/{id}/terms` before resume and passes the current terms and version to the resume action. A change in terms requires explicit confirmation. A watchdog marks overdue calls for reconciliation and keeps the hold. The provider and worker journal must be reconciled before resuming a paused batch.

Before real traffic, configure contact eligibility, suppression and calling-time rules, and an opt-in tenant rollout. The current client asks the operator for permission confirmation. Provider verification, calling policy and journal continuity still require an operational check. No live migration or bulk call is part of this implementation.

## 1. Decisions

| Question | Recommended first release | Reason |
| --- | --- | --- |
| Where is the queue? | Durable batch and item records in PostgreSQL | Admission, wallet changes and call creation can commit together. A restart can resume without the browser. |
| When to reserve? | Immediately before admitting an item to dispatch | Waiting rows carry no financial commitment. A batch can progress even when its theoretical maximum exceeds the wallet. |
| How many calls? | One outstanding outbound call per tenant and one per worker initially | Limits exposure while proving recovery. Different tenants can run on different workers. |
| How to bound spending? | Require a batch spending limit in minor units. Offer the sum of maximum holds as an editable suggestion. | A tenant can limit the run even if more money arrives later. The server rejects any admission that could exceed the limit. |
| What happens with insufficient funds? | Pause the batch, retain the waiting rows and require explicit resume | A subsequent credit must not start unexpected calls. |
| What happens on uncertain delivery? | Keep the original call and hold. Stop new admissions for that tenant until reconciled. | A timeout can follow a successful provider dial. |
| What is the first scope? | Immediate batches, fixed destination order, no automatic redial, no schedules or campaigns | The initial release needs one reliable execution path and a clear cost trail. |

**Product decision to approve** A new single-call request while the tenant is busy would return HTTP 409 with `TENANT_BUSY`. An identical replay still returns the existing call. This is a deliberate change from the current single-call behavior. Gate it with the bulk rollout. A single request should never silently join a batch.

## 2. Existing behavior and gaps

- [OutboundCallService](../src/main/java/com/calling/agent_server/call/service/OutboundCallService.java) authenticates the creator, locks the tenant, checks the idempotency key, validates the agent and prepares runtime metadata. It writes the call and reserves its hold in one transaction. Its operator identity comes from Spring Security, so the scheduler needs a shared internal admission method with an explicit validated actor.
- [CallLogRepository](../src/main/java/com/calling/agent_server/call/repository/CallLogRepository.java) selects up to 20 eligible calls. [OutboundDispatcher](../src/main/java/com/calling/agent_server/call/service/OutboundDispatcher.java) posts these to the private worker and records acknowledgment. The query has no exclusive claim. A single polling thread can still send several calls that overlap in time.
- [WalletService](../src/main/java/com/calling/agent_server/wallet/service/WalletService.java) already locks the wallet, stores the rate and duration on a hold and settles via the authenticated callback. V11 enforces a unique hold per call and a unique ledger entry per call and kind. These remain the financial authority.
- Python's `app/outbound.py` journals incoming dispatches by call ID. It atomically claims each queued dial and uses zero provider HTTP retries. The worker can move to the next dial as soon as the provider responds. Its `app/java_history.py` journal delivers status and transcript events separately.
- The live React dialer hides bulk mode. Its legacy CSV parser splits on commas and tabs, and the legacy submit loop issues separate requests. Quoted CSV, partial uploads and browser reloads need a different path.
- Worker routing is explicit per tenant and agent. A published agent requires a ready runtime and valid route. The number of agents allowed by a plan does not set the number of concurrent calls.

## 3. Ownership and sequence

Java owns admission, capacity, queue state, tenant authorization, billing and reporting. Python owns provider execution, callback authentication, journal recovery, media and uploads. React submits a batch and reads its persisted progress.

```mermaid
sequenceDiagram
    participant UI as Tenant client
    participant J as Java API and scheduler
    participant DB as PostgreSQL
    participant W as Python worker
    participant T as Twilio
    UI->>J: POST batch with stable key
    J->>DB: Commit batch and waiting items
    J-->>UI: 202 and batch ID
    J->>DB: Lock capacity and tenant, admit next row
    Note over DB: Commit call, hold, ledger, item link and dispatch intent together
    J->>W: Private dialout with fixed call ID
    W->>W: Commit journal entry
    W-->>J: 202 accepted
    W->>T: Claim once and dial
    T->>W: Signed callbacks
    W->>J: Existing authenticated call updates
    J->>DB: Settle hold and finish item atomically
    Note over J,DB: Only a settled call frees capacity
    J->>DB: Admit the next eligible item
    UI->>J: Poll batch, costs and call details
```

The batch is a list of intentions. Only admitted items get a `call_logs` record. A waiting or canceled row has no call, SID, transcript, hold or charge. Each admitted item has one immutable call ID, including after restarts. The worker never receives a whole batch.

## 4. Proposed API

All routes are relative to `/api/v1`. Existing single-call and worker APIs remain in use. Tenant identity comes from the authenticated user. Only an active, enabled tenant administrator can submit and manage batches. The authenticated Super Admin can read one explicit tenant's batches. Cross-tenant IDs return 404. Wrong roles return 403.

| Method and path | Behavior |
| --- | --- |
| POST `/call-batches` | Validate and commit the batch. Require `Idempotency-Key`. Return 202 and the batch identity. |
| GET `/call-batches` | Paginated batch list, filter by status and agent. |
| GET `/call-batches/{id}` | Summary, controls, pause reason, counters and monetary totals. |
| GET `/call-batches/{id}/items` | Paginate in input order. Filter by outcome. Include call IDs and saved charges where available. |
| POST `/call-batches/{id}/pause` | Stop future admissions. Allow the admitted call to finish. |
| POST `/call-batches/{id}/resume` | Revalidate eligibility, budget and funds. Refuse unresolved provider outcomes. |
| POST `/call-batches/{id}/cancel` | Cancel waiting rows, allow the admitted call to finish and settle. |
| GET `/admin/tenants/{tenantId}/call-batches` and corresponding detail and item routes | Read-only view with the same totals and existing scoped call detail links. |

Example submission. Numbers are fictional. The budget is a spending ceiling, not the amount to withdraw.

```json
{
  "agentId": "10000000-0000-4000-8000-000000000002",
  "currency": "USD",
  "maxSpendMinor": 250,
  "expectedRatePerMinuteMinor": 30,
  "expectedMaxCallSeconds": 250,
  "targets": [
    {"toNumber":"+12025550101","customerName":"Sam","companyName":"Example"},
    {"toNumber":"+12025550102"}
  ]
}
```

Example accepted response.

```json
{
  "batchId": "10000000-0000-4000-8000-000000000003",
  "status": "QUEUED",
  "total": 2,
  "waiting": 2,
  "admitted": 0,
  "finished": 0,
  "canceled": 0,
  "currency": "USD",
  "maxSpendMinor": 250,
  "chargedMinor": 0,
  "heldMinor": 0,
  "version": 0
}
```

- Start with 100 rows per batch, 500 waiting rows per tenant and a bounded request size. These are proposed limits. Use one API request with normalized JSON rows. Parse CSV in the client with a tested parser that handles quotes, blank rows and headers. Preserve source row numbers for validation errors.
- Validate all rows before committing. Reject duplicate normalized numbers in the same batch and report the conflicting rows. Reuse destination and optional-name validation from `InitiateCallRequest`. Confirm the applicable contact permissions, suppression list and allowed calling times before dispatch. Do not log numbers, prompts or credentials.
- Return 400 for invalid rows, 409 for changed payload under an existing key, 402 if the first hold cannot be funded, 429 for queue limits and 503 for unavailable billing or routing. Check authorization and existing keys before rechecking mutable eligibility. A retry of an accepted batch must still return its identity after the balance changes.
- Use a tenant-scoped key and a canonical payload fingerprint covering agent, ordered normalized rows, currency, displayed rate, call limit and spending limit. Compare the displayed terms to the server’s current policy at submission and return 409 on a mismatch. Preserve the original key across retries. A different key represents a new intentional submission. Reject an identical unfinished batch under a different key with HTTP 409 and its existing ID.
- Mutations use the last observed batch version. Repeating a completed action returns the current state. An outdated conflicting action returns 409. A pause or cancel response identifies an already admitted call that may still dial. No promise of immediate hangup.

## 5. Persistence and invariants

Propose a new Flyway migration after the current V16. Use UUIDs, UTC instants, enum strings with check constraints, JPA entities and repositories. Keep existing V7, V11 and V16 migrations intact. Put schema objects in `voice_agent_platform`, enable RLS and revoke anonymous and authenticated Supabase roles as for the wallet tables.

| Table | Fields and constraints |
| --- | --- |
| `outbound_batches` | `id`, `tenant_id`, `agent_id`, `created_by`, `idempotency_key`, `request_hash`, `currency`, `max_spend_minor`, `status`, `pause_reason`, `pricing_snapshot`, `runtime_fingerprint`, `version`, `created_at`, `updated_at`, `finished_at`. Unique `(tenant_id,idempotency_key)` and `(tenant_id,id)`. Composite FK to the agent. Snapshot only the approved effective pricing and a fingerprint of the agent configuration and route. |
| `outbound_batch_items` | `id`, `tenant_id`, `batch_id`, `position`, `to_number`, optional names, `state`, nullable `call_id`, timestamps. Unique `(batch_id,position)`, `(batch_id,to_number)` and non-null `call_id`. Composite FKs to the batch and to `call_logs(tenant_id,id)`. Only admitted and finished rows have a call ID. |
| `outbound_worker_capacity` | `worker_id` primary key, nullable unique `active_call_id` referencing `call_logs`, `last_admitted_at`. One row per configured outbound worker. A missing row fails admission. Provision rows from trusted worker configuration. |

Use a partial unique index on `wallet_holds(tenant_id) WHERE settled_at IS NULL` **only after** verifying there are no duplicate open holds and the single-call limit is approved. This is the final database guard for one outstanding call. Existing overlapping holds must settle through the normal process before enabling the constraint. Never clear them to make a migration pass.

Add indexes for eligible batches by tenant and age, waiting items by batch and position, and open holds by tenant. Use the existing call metadata for the dispatch intent. Extend it with a claim token, lease expiry, next retry time and attempt count. Protect these fields in `InternalCallService.RESERVED`. A lease is for the HTTP request only. It must never release a wallet hold or a worker slot.

**One source of truth for costs.** Batch totals derive from item-linked holds, including soft-deleted history. Sum settled `charged_minor` for cost and unsettled `amount_minor` for held funds. The ledger remains the audit trail. Do not sum HOLD, CHARGE and RELEASE as spending. Never infer an amount from a transcript, recording length or the current plan.

## 6. State model

| Entity | State | Meaning |
| --- | --- | --- |
| Batch | QUEUED | Accepted and eligible for admission. |
| Batch | RUNNING | At least one item admitted. May wait for capacity between items. |
| Batch | PAUSED | No new admissions. Reason is USER, FUNDS, BUDGET, POLICY_CHANGED, AGENT_UNAVAILABLE, ROUTE_UNAVAILABLE or RECONCILIATION. |
| Batch | CANCELING | Waiting items canceled. One admitted call still needs settlement. |
| Batch | CANCELED | Cancellation complete and no open hold remains. |
| Batch | COMPLETED | Every row finished, including unsuccessful attempts. Show outcome counts separately. |
| Item | WAITING | Unfunded, no call ID. |
| Item | ADMITTED | Linked to a call with an open hold. Use the existing call status for dialing, ringing and connected. |
| Item | FINISHED | Hold settled. A zero charge is a valid final amount. |
| Item | CANCELED | Canceled before admission. No call or debit. |

An unanswered, busy or definitively failed call can finish with zero cost. A completed call with missing duration remains admitted. When settlement arrives, finish the item once and release capacity. If canceled, complete cancellation. Otherwise, if no waiting rows remain, finalize the batch even if it was paused. For remaining rows, keep a manual pause or make the next row eligible.

## 7. Transaction boundaries

**A. Accept the batch.** Revalidate the authenticated user and tenant. Lock the tenant, check the key, validate the agent and route, and check current affordability. Persist the batch and all rows in one transaction. No call or hold on upload. Return after commit. A second tenant cannot replay or read the first tenant's batch.

**B. Admit one row.** A scheduler selects the oldest eligible batch per tenant. Rotate among tenants sharing a worker by least recently admitted tenant, with a stable ID tie-breaker. Derive this ordering from the last admitted item time per tenant, putting tenants with no prior admission first. Use a bounded candidate scan and skip already locked tenants. Recheck the selected batch after taking the tenant lock. The scheduler must never wait on the provider inside a database transaction.

```text
begin
  lock tenant and recheck enabled creator, active tenant and batch state
  lock batch, then first waiting item by position
  lock the agent and validate published status, runtime and trusted route
  lock the worker capacity row
  if tenant or worker has an outstanding call, defer with no financial writes
  lock current billing policy and wallet
  recheck approved price, call limit, currency and agent fingerprint
  if policy changed, pause and require a fresh preview before resume
  if available funds or remaining batch budget < required hold, pause
  create call using the existing single-call admission logic
  reserve wallet, create hold and HOLD ledger entry
  attach call ID to item, occupy capacity, persist dispatch intent
commit
```

The operation uses a deterministic internal key derived from the item UUID. Keep a reserved namespace for internal keys and reject it in public single-call requests. An unexpected reservation error rolls back the whole transaction. Classify the failure in a fresh transaction after rechecking the item and batch. Never leave a partial call row after a rejected hold.

Refactor `OutboundCallService` to expose a package-internal admission path shared by the HTTP controller and scheduler. The scheduler rechecks the original creator's current permissions in the database. It does not store a user token or fabricate an administrator identity. Use the same capacity checks for single calls after the feature is enabled.

**Lock order.** For admissions use tenant → batch → item → agent → worker capacity → billing policy → wallet. Settlement locks the call first, then takes the tenant, batch, item and worker locks before the hold and wallet. Never lock an existing call while holding a tenant or batch lock. Read outstanding calls without locking them under the tenant lock. A single-call replay is a read. Pause and cancel acquire the tenant and batch locks before changing waiting items. Use short transactions and bounded retries for database lock conflicts.

**C. Dispatch.** Claim the committed intent with a conditional update and an expiring token. Commit before HTTP. Build the request from the existing frozen call runtime and hold. Only the current claimant can acknowledge the result. A 202 means the worker stored the request. Verify the response call ID before acknowledging. It does not prove a connection. Retry transport failures with bounded backoff, same call ID, same body, same worker and same persistent journal. On 409, route drift or exhausted attempts, stop and reconcile. Never switch journals on an uncertain dispatch.

**D. Settle.** Extend the existing `InternalCallService.update` transaction. On a verified terminal event, call the existing wallet settlement logic. A missing duration on a completed or answered call does not settle the hold. Only after settlement succeeds, transition the item to FINISHED, clear the matching worker slot and advance the batch state in that same transaction. A duplicate callback sees the settled hold and has no second effect. If the database commit fails, the worker retries the event. The next item starts in a separate transaction after commit. Transcript and recording delivery may finish later.

**E. Cancel or pause.** Serialize with admission. If cancellation wins, no new call exists. If admission wins, the call can still reach the provider. Cancel only remaining WAITING items. Releasing an admitted hold requires a confirmed terminal outcome. The interface must explain this boundary before confirmation.

## 8. Wallet calculation and budget

All values below are USD cents. Use the effective pricing returned by Java, including any existing tenant override. Free figures apply after V16. The live V15 environment may still return Basic terms.

| Plan | Rate per minute | Maximum seconds | Required hold | Charge for 38 seconds | Release |
| --- | ---: | ---: | ---: | ---: | ---: |
| Free | 30 | 250 | 125 | 19 | 106 |
| Basic | 20 | 300 | 100 | 13 | 87 |

```text
hold = ceil(rateMinor × maxSeconds / 60)
charge = ceil(rateMinor × min(verifiedSeconds, maxSeconds) / 60)
release = hold − charge
available = balance − reserved
remainingBatchBudget = maxSpendMinor − settledCharges − openHolds
```

Use the existing decimal arithmetic and round once per call. Cap a provider overrun at the saved hold and preserve the reported duration in history. Zero billable seconds releases the full hold. Never apply a new plan to a call that has already been reserved.

**Example** A Free tenant starts with $10 and submits 20 rows with a $3 spending limit. The first row reserves $1.25, leaving $8.75 available. After a 38-second call the balance is $9.81 and the batch has $2.81 remaining. The second row can start. If the remaining budget drops to $1.24, pause even if the wallet still contains funds. The first release keeps the limit immutable. A budget-blocked batch can be canceled and the remaining rows submitted as a new batch after explicit confirmation.

**Repricing.** At admission compare the current effective rate and maximum duration with the accepted snapshot. If changed, pause for explicit confirmation. Resume must include the new observed terms and a version check. Reject if terms drift again. An existing call always uses its original hold. Apply the same rule to a changed agent runtime or route. An unpublished or deleted agent blocks resume.

## 9. Recovery rules

| Event | Action |
| --- | --- |
| Browser disconnects after submission | Fetch the original batch by replaying the same key. The queue continues independently. |
| Java crashes before admission commits | Database rollback leaves the item waiting and funds available. |
| Java crashes after admission commits | The committed call intent and hold survive. Recover the same request after the dispatch lease expires. |
| Worker accepts the request but its HTTP response is lost | Replay to the same durable journal with the same call ID and body. The journal returns the existing reservation. |
| Worker restarts with a queued request | Resume the queued row. A row already marked dialing must be reconciled before any further action. |
| Provider timeout or missing SID | Keep the hold and slot. Pause and alert. Accept late signed callbacks. Never create a replacement call automatically. |
| Completed callback without duration | Keep the hold. Replay the verified duration through the existing worker endpoint. An older event cannot overwrite a final charge. |
| Late transcripts or recording uploads | Retry through the existing worker journal. Keep billing complete and show media as pending. |
| Operator cancels during a network failure | Cancel waiting items. Keep the admitted item visible until the provider outcome is known. |

A watchdog scans for aged intents, unacknowledged dispatches, stale open holds and unresolved terminal events. Initial alert thresholds can be 60 seconds for missing acknowledgment and the saved call limit plus a callback grace interval for missing terminal events. Thresholds trigger a review only. Verify the provider account, call identity and final status before replay. For a known SID, query the provider through the assigned worker. With an unknown SID, require evidence from the journal and provider before any manual action. An absent or replaced worker journal disables automatic replay.

## 10. Client and operations

- Restore bulk mode in `InitiateCallCard.tsx` for Java-backed accounts. Show the agent, valid row count, rejected lines, available funds, required hold, maximum exposure and the spending limit before submission. Require an explicit confirmation. Keep the existing single dialer.
- Add `batchApi.ts` using the shared bearer RTK Query client. Keep one opaque submission key for each pending attempt. Do not persist CSV content or financial state in browser storage. After reload, retrieve accepted batches from Java.
- Show batch list and detail, status counts, pause reason, current call, actual cost, held funds and remaining budget. Poll active batches every five seconds and refresh wallet and ledger after settlement. Stop polling terminal batches. Link to the existing tenant-scoped call, transcript and recording views. Show **Waiting** before admission and **Awaiting settlement** for an incomplete provider outcome.
- Super Admin selects a tenant and sees the same read-only detail. Tenant admins can pause, resume and cancel their own work. Add a clear explanation when a single call is blocked by the active batch.
- Log only opaque batch, item, tenant, call and worker identifiers with transition and error codes. Monitor waiting age, admission latency, occupied capacity, retries, unresolved holds, duplicate callbacks and wallet reconciliation failures. Alert on a slot with no open hold or an admitted item without its call. Keep tenant and destination identifiers out of metric labels.
- Establish contact authorization, suppression and calling-time rules for the intended markets before real traffic. Keep a tenant-scoped audit of submission, confirmation and cancellation. Define retention for private destination details and preserve the minimal billing and idempotency records after redaction.

## 11. Implementation and acceptance

| Phase | Work | Exit criteria |
| --- | --- | --- |
| 1. Admission and persistence | Add migration, JPA entities, repositories, batch creation and scoped reads. Extract common admission. Keep execution disabled. | Concurrent submissions with the same key create one batch. Invalid rows create no data. Another tenant cannot read or mutate it. |
| 2. Queue and wallet | Implement capacity, scheduler, dispatch claim, settlement hook, pause and cancel. Use PostgreSQL Testcontainers and a fake worker. | Two Java schedulers cannot admit the same row or exceed the capacity limit. Competing single calls and batches cannot overspend. |
| 3. Worker recovery | Exercise the real Python journal with mocked Twilio and storage. Test duplicate posts, delayed events, journal restart and interrupted provider requests. | One provider attempt per admitted call ID. Ambiguous attempts stay reserved. Verified settlement resumes the queue exactly once. |
| 4. Client | Add preview, batch history, controls and costs. Verify both roles in browser tests. | Upload retry and page reload preserve one batch. Costs equal the ledger. No tenant leakage. |
| 5. Staged rollout | Run a small opt-in tenant test with approved destinations and a capped budget. Enable by tenant only after the mocked suite and operational checks pass. | Reconcile every call, hold, charge, release and transcript. Check alerts and recovery before increasing concurrency. |

**Required test cases**

1. Submit a batch twice concurrently, then change the payload under the same key. Check one batch, one item per destination and HTTP 409 for the conflict.
2. Admit two batches and a direct call concurrently under one tenant. Only one open hold and one worker slot may exist. Test independent tenants on separate workers and fair progress on a shared worker.
3. Kill Java before and after commit. Drop worker acknowledgments. Restart Python with the original journal. Confirm one provider attempt and one immutable call ID.
4. Send duplicate, stale and out-of-order callbacks, then a terminal update without duration. Verify that no next call starts until verified settlement. Replay the final duration and check one charge.
5. Exercise 0, 1, 38, 60, fractional, maximum and overrun durations. Check that `charge + release = hold` and that reserved funds equal the sum of open holds.
6. Race cancellation against admission. Test user disablement, tenant suspension, agent deletion and plan changes between rows. Verify that waiting items cannot bypass eligibility.
7. Exhaust wallet funds and separately exhaust batch budget. Verify explicit resume after funding, no automatic dial on top-up and no charge for waiting rows.
8. Test delayed transcript and recording arrival, scoped Super Admin reads, cross-tenant denials, mobile views and costs retained after call soft deletion.

**Rollout controls.** Use a server-side bulk feature switch. On rollback stop new admissions, drain admitted calls and keep authenticated callbacks, settlement and replay operational. Preserve the schema and journals. Do not run an older dispatcher concurrently with the new claim logic. Avoid increasing concurrency until throughput, provider limits and failure recovery are measured.

**Open decisions before implementation**

- Approve the shared one-call limit and HTTP 409 behavior for new single calls while busy.
- Approve mandatory spending caps, explicit resume, the 100-row limit and contact eligibility rules.
- Confirm that a first rollout uses the same persistent worker journal for retries and that an operator can reconcile uncertain provider outcomes.
- Decide whether the initial release needs manual batch scheduling. The proposed scope starts immediately after confirmation.
