# Tenant wallet

Every new outbound call requires a prepaid hold. V11 stores one wallet per funded tenant, one hold per billed call and a transaction ledger. Unfunded tenants see zero without creating a wallet or a ledger entry. A first credit creates the wallet. Inbound calls are unchanged.

## Super Admin configuration

V12 stores platform defaults in `wallet_settings` and optional tenant overrides in `wallet_tenant_pricing`. V13 enables USD billing at $0.20 per minute for up to 300 seconds on unconfigured installations with no conflicting wallet currency. It preserves administrator settings, overrides, balances and history. A previously saved disabled configuration stays paused until a Super Admin enables it. Review legacy pending calls without holds before rollout. They remain in history and will not dispatch automatically.

1. Sign in as a Super Admin and open **Wallet settings**. Confirm the currency, per-minute price and maximum call duration (1 to 14,400 seconds, subject to provider limits).
2. Select **Enable outbound wallet billing** and **Save defaults**. Pausing billing blocks new outbound calls and new credits with HTTP 503. Existing holds keep their original terms. The first funded wallet locks the platform currency.
3. To override the default rate and duration, select a business account and save tenant pricing. **Use platform defaults** removes the override. Tenants see their effective price and balance in **Wallet**.

## Managing a tenant wallet

Open **Business accounts**, search by business name or administrator email and select **Manage wallet**. The same controls are available under **Wallet settings**. Confirm the business, administrator email and tenant ID before making a change. The account panel reads only the selected tenant's balance and ledger. It displays available funds, total funds, open holds, effective rate and maximum cost per call. When billing is paused, Super Admins can still inspect balances, history and saved pricing.

Record a manual credit only after confirming an external payment. Reuse its original reference on a retry. The client refreshes the ledger and balance after a successful credit. Manual credits carry `source: MANUAL`. Only the scoped Super Admin ledger includes the payment `reference` and `creditedBy` user ID. The tenant ledger omits both fields. A credit does not change the tenant's pricing or release existing holds.

The API uses integer minor units. To apply the prepaid defaults through `PUT /api/v1/admin/wallet/settings`, submit this body.

```json
{"enabled":true,"currency":"USD","ratePerMinuteMinor":20,"maxCallSeconds":300}
```

## API

Use the Java development Swagger UI at http://localhost:8081/swagger-ui/index.html and authorize with bearerAuth.

| Method and path | Access | Behavior |
| --- | --- | --- |
| GET /api/v1/admin/wallet/settings | Enabled Super Admin | Read defaults and whether currency is locked. |
| PUT /api/v1/admin/wallet/settings | Enabled Super Admin | Save the platform billing switch, currency, rate and duration. |
| GET /api/v1/admin/tenants/{tenantId}/wallet | Enabled Super Admin | Same balance fields as GET /wallet for the specified tenant. Unfunded tenants return zero. |
| GET /api/v1/admin/tenants/{tenantId}/wallet/transactions?page=0&size=20 | Enabled Super Admin | Paginated ledger for this tenant, newest first. Maximum size 100. |
| GET /api/v1/admin/tenants/{tenantId}/wallet/pricing | Enabled Super Admin | Read effective pricing and the overridden flag. |
| PUT /api/v1/admin/tenants/{tenantId}/wallet/pricing | Enabled Super Admin | Set ratePerMinuteMinor and maxCallSeconds for one tenant. |
| DELETE /api/v1/admin/tenants/{tenantId}/wallet/pricing | Enabled Super Admin | Restore platform defaults for one tenant. |
| GET /api/v1/wallet | Active tenant admin | Returns enabled, currency, balanceMinor, reservedMinor, availableMinor, ratePerMinuteMinor, maxCallSeconds and maxCallCostMinor. |
| GET /api/v1/wallet/transactions?page=0&size=20 | Active tenant admin | Returns the tenant ledger, newest first. Maximum size 100. |
| POST /api/v1/admin/tenants/{tenantId}/wallet/credits | Enabled Super Admin | Records funds confirmed outside the platform. Requires Idempotency-Key and a positive integer amountMinor. |

Use one unique key per confirmed payment. Reusing the same key and amount returns the current balance without another credit. A different amount with the same key returns 409. Funding is disabled when billing is off. The credit records the administrator's user ID. No payment gateway is connected.

```http
POST /api/v1/admin/tenants/{tenantId}/wallet/credits
Authorization: Bearer <super-admin-jwt>
Idempotency-Key: sample-credit-001
Content-Type: application/json

{"amountMinor":1000}
```

## Prepaid plan catalog

V14 adds `credit_plans` and an administrative `credit_plan_revisions` history. There are no sample plans, assignments, purchases or wallet conversions. Creation and each changed version write the plan and its audit snapshot in the same transaction.

Super Admins open **Plans** to save drafts, edit, publish or archive. Active tenant admins see the published catalog in **Wallet**. The tenant's existing wallet currency takes precedence over the platform default for an unfunded tenant. Tenant responses exclude administrative timestamps and user IDs. The client does not import demo plans. The catalog is informational until checkout is implemented. Publication never changes the active calling rate, wallet balance or reserved funds.

| Method and path | Access | Behavior |
|---|---|---|
| GET /api/v1/admin/plans | Enabled Super Admin | All plans. Optional `status` filter accepts DRAFT, PUBLISHED or ARCHIVED. |
| POST /api/v1/admin/plans | Enabled Super Admin | Creates a draft at version 0. Returns HTTP 201. |
| GET /api/v1/admin/plans/{planId} | Enabled Super Admin | Current terms, version and audit fields. |
| PATCH /api/v1/admin/plans/{planId} | Enabled Super Admin | Supply the observed version and changed fields. Returns the saved version. |
| GET /api/v1/plans | Active tenant admin | Published plans matching the wallet currency. |
| GET /api/v1/plans/{planId} | Active tenant admin | One eligible plan. Missing, unpublished and mismatched plans return HTTP 404. |

Lists use zero-based `page` and `size` from 1 to 100 (default 20), sorted by featured first, then UUID. Multiple plans can be featured. The catalog uses the existing bearer token and page response.

Example draft for a test environment

```json
{
  "name": "Example package",
  "description": "One-time calling package",
  "currency": "USD",
  "priceMinor": 1200,
  "credits": 750,
  "walletCreditMinor": 1000,
  "ratePerMinuteMinor": 15,
  "maxCallSeconds": 300,
  "featured": true
}
```

The price is $12, the displayed count is 750 and the proposed wallet deposit is $10. These independent fields do not establish a credit conversion. Price, deposit and display count must be positive safe integers. The rate and duration inherit platform settings at creation if omitted. Currency must match the platform when creating or publishing and cannot be changed on an existing plan.

To publish, send `{"version":0,"status":"PUBLISHED"}` using the returned version. Use the latest version again to archive or edit. HTTP 409 with `PLAN_CHANGED` indicates another edit won. Reload and review before resubmitting. Published edits are immediately visible to eligible tenants.

## Call accounting

The existing POST /api/v1/calls reserves the maximum cost in the same transaction as call creation. A balance below the required amount returns HTTP 402 and rolls back the call. The call idempotency key also protects the hold. Inbound calls bypass this flow.

The worker sends the reserved duration to Twilio as `time_limit`. Java charges `ceil(rateMinor × min(billableSeconds, maxSeconds) / 60)` using decimal arithmetic. Round once at settlement. Zero seconds costs zero. At $0.20/minute a call reserves $1.00 for 300 seconds. A 90-second call costs $0.30, and 90.01 seconds costs $0.31. If the provider reports 345 seconds, retain that duration in history and charge only $1.00. The platform absorbs the overrun. Available balance equals total balance minus open holds.

The ledger records positive amounts. CREDIT increases total funds, HOLD reduces available funds, CHARGE consumes reserved funds and RELEASE restores the unused portion. Each call can have at most one entry of each kind.

The first terminal update with a duration settles the hold. Charges are capped at the reserved amount. An unanswered terminal failure without a duration releases its hold. When a completed or answered call lacks a duration, the hold stays open until a duration arrives through the existing authenticated call update API. Ambiguous dispatches stay reserved while awaiting reconciliation. An open hold prevents call deletion.

### Missing callbacks and recovery

The hold is durable. A timeout alone does not prove that a call failed. Never redial or release funds solely because the time limit elapsed. Reconcile the call ID and SID against the worker journal and provider record. The assigned worker can replay the verified terminal event through `PATCH /api/v1/internal/calls/{callId}`. After a terminal event without duration, send a duration-only patch or replay the same terminal status and sequence with the missing duration. An older sequence cannot settle the hold. The first final duration is retained and repeated settlement is a no-op.

There is no scheduled provider lookup. If the worker cannot deliver the event, the reservation remains open for reconciliation. Do not invent a duration or edit the wallet balance to clear it.
