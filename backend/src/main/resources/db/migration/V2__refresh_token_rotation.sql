-- Why a refresh token was revoked. Only ROTATED tokens get a short grace period when they are presented again
-- (two tabs racing one refresh); logout, family revocation after reuse and account deactivation never do.
-- Rows revoked before this migration keep NULL, which counts as "no grace".
ALTER TABLE refresh_tokens
    ADD COLUMN revoked_reason VARCHAR(20)
        CHECK (revoked_reason IN ('ROTATED', 'LOGOUT', 'REUSE', 'DEACTIVATED'));
