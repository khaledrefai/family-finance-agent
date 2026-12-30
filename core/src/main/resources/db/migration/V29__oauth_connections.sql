-- Connecting Claude or ChatGPT to the app (OAuth 2.1 with PKCE). Each person signs in with their own app login on
-- the app's /connect page; the assistant then acts as that member, with the same roles and checks as the app.
-- Clients register themselves (dynamic client registration). Codes and refresh tokens are stored as SHA-256 hashes.
CREATE TABLE oauth_client (
    client_id      VARCHAR(64) PRIMARY KEY,
    client_name    VARCHAR(100) NOT NULL,
    redirect_uris  TEXT[] NOT NULL,
    -- Only for a client that asked for a secret at registration; most assistants are public clients (PKCE only)
    client_secret_hash VARCHAR(64),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE oauth_code (
    code_hash       VARCHAR(64) PRIMARY KEY,
    client_id       VARCHAR(64) NOT NULL REFERENCES oauth_client (client_id) ON DELETE CASCADE,
    member_id       UUID NOT NULL REFERENCES member (id) ON DELETE CASCADE,
    redirect_uri    TEXT NOT NULL,
    code_challenge  VARCHAR(128) NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    used            BOOLEAN NOT NULL DEFAULT false
);

-- One connection: a member allowed one assistant. Disconnect sets revoked_at; its access tokens stop at once.
CREATE TABLE oauth_grant (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id     VARCHAR(64) NOT NULL REFERENCES oauth_client (client_id) ON DELETE CASCADE,
    member_id     UUID NOT NULL REFERENCES member (id) ON DELETE CASCADE,
    family_id     UUID NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    refresh_hash  VARCHAR(64) NOT NULL UNIQUE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at    TIMESTAMPTZ
);
CREATE INDEX oauth_grant_family_idx ON oauth_grant (family_id, created_at DESC);
