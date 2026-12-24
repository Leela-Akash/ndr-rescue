-- The city is needed to write a corrected address; keeping it saves a TMS call.
ALTER TABLE conversations ADD COLUMN city text;
