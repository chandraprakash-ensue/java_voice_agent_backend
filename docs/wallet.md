# Tenant wallet

Wallet billing applies to new outbound reservations when enabled. V11 adds one wallet per funded tenant, one hold per billed call and a transaction ledger. The migration leaves historical calls and existing balances untouched. Deploy the worker that accepts maxDurationSeconds before enabling billing. The worker forwards that value to Twilio as time_limit.

## Super Admin configuration

V12 stores platform defaults in `wallet_settings` and optional tenant overrides in `wallet_tenant_pricing`. The migration starts billing disabled and preserves the currency of existing wallets when they share one currency. Review the settings before enabling billing. Java reads the database on each reservation. The former wallet environment variables have no effect.

1. Sign in as a Super Admin and open **Wallet settings** in the sidebar. Enter a supported ISO 4217 currency, a per-minute price in major units and a limit of 1–14400 seconds within the provider account's limits. For example, enter `INR`, `1.01` and `60`.
2. Select **Enable outbound wallet billing** and **Save defaults**. Disabling billing allows unbilled calls and stops new credits. Open holds settle using their original terms. The first funded wallet locks the platform currency.
3. To override the default rate and duration, select a business account and save tenant pricing. **Use platform defaults** removes the override. Tenants see their effective price and balance in **Plan & usage**.

The API accepts integer minor units. For INR, 101 paise equals ₹1.01. A platform update uses the following body.

```json
{"enabled":true,"currency":"INR","ratePerMinuteMinor":101,"maxCallSeconds":60}
```

## API

Use the Java development Swagger UI at http://localhost:8081/swagger-ui/index.html and authorize with bearerAuth.

| Method and path | Access | Behavior |
| --- | --- | --- |
| GET /api/v1/admin/wallet/settings | Enabled Super Admin | Read defaults and whether currency is locked. |
| PUT /api/v1/admin/wallet/settings | Enabled Super Admin | Save the platform billing switch, currency, rate and duration. |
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

## Call accounting

The existing POST /api/v1/calls reserves the maximum cost in the same transaction as call creation. A balance below the required amount returns HTTP 402 and rolls back the call. The call idempotency key also protects the hold. Inbound calls bypass this flow.

The calculation rounds upward once to the nearest minor unit. With the sample rate, a 60-second limit holds 101 paise. A 38-second call costs 64 paise. The wallet releases 37 paise and retains 936 of the original 1000 paise. Available balance equals total balance minus open holds.

The ledger records positive amounts. CREDIT increases total funds, HOLD reduces available funds, CHARGE consumes reserved funds and RELEASE restores the unused portion. Each call can have at most one entry of each kind.

The first terminal update with a duration settles the hold. Charges are capped at the reserved amount. An unanswered terminal failure without a duration releases its hold. When a completed or answered call lacks a duration, the hold stays open until a duration arrives through the existing authenticated call update API. Ambiguous dispatches stay reserved while awaiting reconciliation. An open hold prevents call deletion.

Use isolated providers for a test. Credit the tenant, repeat the same request, then initiate a simulated outbound call. Confirm the hold and the provider time limit. Send a completed callback with a 38-second duration twice. Check that the dashboard shows the final available balance and only one charge. Repeat with insufficient funds and verify no call is queued.
