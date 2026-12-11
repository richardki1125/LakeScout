-- ============================================================================
-- Migration: Add password_reset_codes table for 6-digit email password resets
-- ============================================================================
BEGIN;

CREATE TABLE IF NOT EXISTS password_reset_codes (
    reset_id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    code_hash VARCHAR(255) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts SMALLINT NOT NULL DEFAULT 0,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_password_reset_codes_user_active
    ON password_reset_codes (user_id, created_at DESC)
    WHERE used_at IS NULL;

COMMIT;
