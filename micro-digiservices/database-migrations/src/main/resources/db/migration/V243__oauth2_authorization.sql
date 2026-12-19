-- V243 : les autorisations OAuth2 (jetons de renouvellement) passent de la MEMOIRE a la base.
--
-- POURQUOI. Sans table, Spring Authorization Server gardait les autorisations en memoire :
-- chaque redemarrage de l'authorizationserver (donc chaque deploiement sur test ou main)
-- effacait les jetons de renouvellement, et TOUS les telephones devaient retaper adresse et
-- mot de passe (constate le 14/12/2026, « Your session has expired »). Rangees ici, les
-- sessions survivent aux deploiements : l'agent rouvre l'application avec son seul code PIN.
--
-- Schema fourni par Spring Authorization Server 1.4 (oauth2-authorization-schema.sql), avec
-- « blob » remplace par « text » comme sa documentation le demande pour PostgreSQL. Le service
-- lit le type des colonnes au demarrage et s'y adapte.
--
-- Ce qu'elle contient : pour chaque session, le client, l'utilisateur et ses jetons. Le mot de
-- passe et le secret de double authentification ne sont PAS ranges (ignores a l'ecriture, voir
-- AutorisationsPersistantesConfig). Les lignes perimees sont purgees chaque nuit.

CREATE TABLE IF NOT EXISTS oauth2_authorization (
    id                            VARCHAR(100)  NOT NULL,
    registered_client_id          VARCHAR(100)  NOT NULL,
    principal_name                VARCHAR(200)  NOT NULL,
    authorization_grant_type      VARCHAR(100)  NOT NULL,
    authorized_scopes             VARCHAR(1000) DEFAULT NULL,
    attributes                    TEXT          DEFAULT NULL,
    state                         VARCHAR(500)  DEFAULT NULL,
    authorization_code_value      TEXT          DEFAULT NULL,
    authorization_code_issued_at  TIMESTAMP     DEFAULT NULL,
    authorization_code_expires_at TIMESTAMP     DEFAULT NULL,
    authorization_code_metadata   TEXT          DEFAULT NULL,
    access_token_value            TEXT          DEFAULT NULL,
    access_token_issued_at        TIMESTAMP     DEFAULT NULL,
    access_token_expires_at       TIMESTAMP     DEFAULT NULL,
    access_token_metadata         TEXT          DEFAULT NULL,
    access_token_type             VARCHAR(100)  DEFAULT NULL,
    access_token_scopes           VARCHAR(1000) DEFAULT NULL,
    oidc_id_token_value           TEXT          DEFAULT NULL,
    oidc_id_token_issued_at       TIMESTAMP     DEFAULT NULL,
    oidc_id_token_expires_at      TIMESTAMP     DEFAULT NULL,
    oidc_id_token_metadata        TEXT          DEFAULT NULL,
    refresh_token_value           TEXT          DEFAULT NULL,
    refresh_token_issued_at       TIMESTAMP     DEFAULT NULL,
    refresh_token_expires_at      TIMESTAMP     DEFAULT NULL,
    refresh_token_metadata        TEXT          DEFAULT NULL,
    user_code_value               TEXT          DEFAULT NULL,
    user_code_issued_at           TIMESTAMP     DEFAULT NULL,
    user_code_expires_at          TIMESTAMP     DEFAULT NULL,
    user_code_metadata            TEXT          DEFAULT NULL,
    device_code_value             TEXT          DEFAULT NULL,
    device_code_issued_at         TIMESTAMP     DEFAULT NULL,
    device_code_expires_at        TIMESTAMP     DEFAULT NULL,
    device_code_metadata          TEXT          DEFAULT NULL,
    PRIMARY KEY (id)
);

-- Les recherches du service se font par valeur de jeton (egalite exacte). Un index de hachage
-- suffit et ne bute pas sur la longueur des jetons (un JWT depasse la limite d'un btree).
CREATE INDEX IF NOT EXISTS idx_oauth2_authorization_refresh
    ON oauth2_authorization USING hash (refresh_token_value);
CREATE INDEX IF NOT EXISTS idx_oauth2_authorization_access
    ON oauth2_authorization USING hash (access_token_value);
CREATE INDEX IF NOT EXISTS idx_oauth2_authorization_code
    ON oauth2_authorization USING hash (authorization_code_value);
CREATE INDEX IF NOT EXISTS idx_oauth2_authorization_state
    ON oauth2_authorization (state);
CREATE INDEX IF NOT EXISTS idx_oauth2_authorization_principal
    ON oauth2_authorization (principal_name);

COMMENT ON TABLE oauth2_authorization IS
'V243 : sessions OAuth2 (jetons de renouvellement) rangees en base pour survivre aux deploiements. Sans mot de passe ni secret MFA. Purge nocturne des lignes perimees (AutorisationsPersistantesConfig).';
