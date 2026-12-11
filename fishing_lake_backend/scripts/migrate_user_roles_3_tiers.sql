-- ============================================================================
-- Migration: Restrict users.role strictly to 3 roles ('user', 'owner', 'admin')
-- ============================================================================
BEGIN;

UPDATE users
SET role = 'user'
WHERE role IS NULL OR role NOT IN ('user', 'owner', 'admin');

ALTER TABLE users
    ALTER COLUMN role SET DEFAULT 'user',
    ALTER COLUMN role SET NOT NULL;

ALTER TABLE users
    DROP CONSTRAINT IF EXISTS users_role_check;

ALTER TABLE users
    ADD CONSTRAINT users_role_check
    CHECK (role IN ('user', 'owner', 'admin'));

COMMIT;
