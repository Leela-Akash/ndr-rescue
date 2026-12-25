-- When the desk said it had dealt with a chat, and which failed or unconfirmed writes it knew about then.
-- A later customer message, or a write not on that list, undoes it.
ALTER TABLE conversations ADD COLUMN handled_at timestamptz;
ALTER TABLE conversations ADD COLUMN handled_writes text[];
