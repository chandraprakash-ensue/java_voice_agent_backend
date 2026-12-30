-- Initialize only the unconfigured V12 singleton. Never reinterpret another
-- currency, an administrator's saved settings, or any existing ledger amount.
UPDATE voice_agent_platform.wallet_settings
SET enabled = true,
    currency = 'USD',
    rate_per_minute_minor = 20,
    max_call_seconds = 300,
    updated_at = now()
WHERE singleton
  AND updated_by IS NULL
  AND rate_per_minute_minor IS NULL
  AND (currency IS NULL OR currency = 'USD')
  AND NOT EXISTS (
      SELECT 1 FROM voice_agent_platform.wallets WHERE currency <> 'USD'
  );
