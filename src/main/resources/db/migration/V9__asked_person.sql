-- When the customer last asked to talk to a person: the desk's reason for this chat until it is handled.
ALTER TABLE conversations ADD COLUMN asked_person_at timestamptz;
