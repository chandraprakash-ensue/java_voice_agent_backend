# Tenant wallet

Every new outbound call requires a prepaid hold. V11 stores one wallet per funded tenant, one hold per billed call and a transaction ledger. Unfunded tenants see zero without creating a wallet or a ledger entry. A first credit creates the wallet. Inbound calls are unchanged.

## Free plan and organisation review

V16 moves automatic Basic assignments to Free, preserving grants, balances, ledger entries, agent records and open holds. New tenants receive Free at registration. Login fills an absent assignment and preserves upgrades. Free allows one agent, USD 0.30 per minute and 250 seconds per call. Basic allows two agents at USD 0.20 per minute for 300 seconds. The subscription amount is the wallet funding amount for paid plans. The Free allowance is USD 10 once after approval. No purchase or automatic upgrade is available.

All non-deleted agents count toward the limit. Agent creation locks the tenant and returns HTTP 409 with an upgrade message at capacity. Existing agents remain available. Older tenant pricing overrides retain precedence.

New accounts begin with PENDING_VERIFICATION and NOT_SUBMITTED. The tenant requests and confirms codes using authenticated POST requests to `/api/v1/auth/verification/{EMAIL|PHONE}/send` and `/confirm` with a JSON code string. Codes expire after ten minutes, with five attempts and a one-minute resend delay. Both verified contacts move the tenant to ACTIVE and the organisation to PENDING. Super Admin approval through PATCH `/api/v1/admin/tenants/{tenantId}/review-status` grants the allowance once in the same transaction. The legacy trial-review route checks the same verification requirements. Repeated approval does not repeat the grant.

Configure RESEND_API_KEY, RESEND_FROM_EMAIL, TWILIO_ACCOUNT_SID, TWILIO_AUTH_TOKEN and TWILIO_VERIFY_SERVICE_SID in the ignored local configuration or service environment. Use a verified sender and a Twilio Verify service configured for SMS. The endpoints return HTTP 503 when delivery is unavailable. Keep credentials server-side.

Tenant and scoped Super Admin wallet and transaction endpoints expose monetary amounts. Call history includes currency, heldMinor, chargedMinor, ratePerMinuteMinor and maxCallSeconds. A pending charge has a hold and null chargedMinor. Zero indicates a settled call without a deduction. Unbilled history has no hold.

## Call settlement

The existing POST /api/v1/calls reserves the maximum cost in the same transaction as call creation. A balance below the required amount returns HTTP 402 and rolls back the call. The call idempotency key also protects the hold. Inbound calls bypass this flow.

The worker sends the reserved duration to Twilio as `time_limit`. Java charges `ceil(rateMinor × min(billableSeconds, maxSeconds) / 60)` using decimal arithmetic. Round once at settlement. Zero seconds costs zero. At $0.20/minute a call reserves $1.00 for 300 seconds. A 90-second call costs $0.30, and 90.01 seconds costs $0.31. If the provider reports 345 seconds, retain that duration in history and charge only $1.00. The platform absorbs the overrun. Available balance equals total balance minus open holds.

The ledger records positive amounts. CREDIT increases total funds, HOLD reduces available funds, CHARGE consumes reserved funds and RELEASE restores the unused portion. Each call can have at most one entry of each kind.

The first terminal update with a duration settles the hold. Charges are capped at the reserved amount. An unanswered terminal failure without a duration releases its hold. When a completed or answered call lacks a duration, the hold stays open until a duration arrives through the existing authenticated call update API. Ambiguous dispatches stay reserved while awaiting reconciliation. An open hold prevents call deletion.

### Missing callbacks and recovery

The hold is durable. A timeout alone does not prove that a call failed. Never redial or release funds solely because the time limit elapsed. Reconcile the call ID and SID against the worker journal and provider record. The assigned worker can replay the verified terminal event through `PATCH /api/v1/internal/calls/{callId}`. After a terminal event without duration, send a duration-only patch or replay the same terminal status and sequence with the missing duration. An older sequence cannot settle the hold. The first final duration is retained and repeated settlement is a no-op.

There is no scheduled provider lookup. If the worker cannot deliver the event, the reservation remains open for reconciliation. Do not invent a duration or edit the wallet balance to clear it.
