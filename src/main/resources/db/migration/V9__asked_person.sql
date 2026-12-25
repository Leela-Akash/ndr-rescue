-- The customer asked to talk to a person: the desk's reason for this chat.
ALTER TABLE conversations ADD COLUMN asked_person boolean NOT NULL DEFAULT false;
