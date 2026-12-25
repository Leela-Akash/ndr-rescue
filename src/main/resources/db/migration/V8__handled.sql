-- When the desk said it had dealt with a chat. A later customer message or failed write undoes it.
ALTER TABLE conversations ADD COLUMN handled_at timestamptz;
