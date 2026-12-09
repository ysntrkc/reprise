ALTER TABLE api_token_scopes DROP CONSTRAINT chk_api_token_scopes_scope;
ALTER TABLE api_token_scopes ADD CONSTRAINT chk_api_token_scopes_scope CHECK (scope IN (
    'exercises:read','exercises:write',
    'sessions:read','sessions:write',
    'routines:read','routines:write',
    'measurements:read','measurements:write',
    'symptoms:read','symptoms:write',
    'analytics:read',
    'places:read'
));
