-- When the credential on this row was last set: by registration, by PUT /users/me/password, or
-- by recovery. A password change already sweeps every refresh token, but an access token is a
-- signed bearer credential that no table is consulted for, so one issued minutes earlier kept
-- working for the rest of its fifteen minutes. Every access token now carries this value as a
-- claim and the JWT filter refuses a token that does not match the row.
--
-- Backfilled from created_at rather than from now(): the column has to mean the same thing on
-- every row, and for an account that has never changed its password the credential was set when
-- the account was created. It is not a guess about tokens already in the wild — those carry no
-- claim at all and are refused whatever this value is, which is the one-time cost of the change
-- and is repaired by the refresh token the client still holds.
--
-- Added nullable, backfilled, then made NOT NULL, and only then given a default. Adding it with
-- the default in place would have stamped every existing row with the migration time instead.
ALTER TABLE users ADD COLUMN credentials_changed_at timestamptz;
UPDATE users SET credentials_changed_at = created_at;
ALTER TABLE users ALTER COLUMN credentials_changed_at SET NOT NULL;

-- The default is for rows inserted outside the application — a seed script, an operator's psql
-- session — and now() is the fail-safe answer for one: no token can predate a row that did not
-- exist. It cannot hide an application that forgets the column, because Hibernate names every
-- mapped column on an insert and would write an explicit NULL into a NOT NULL column.
ALTER TABLE users ALTER COLUMN credentials_changed_at SET DEFAULT now();
