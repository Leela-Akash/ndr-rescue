-- When the courier's attempt failed, so the console can say how many customers were reached within 30 minutes.
ALTER TABLE conversations ADD COLUMN attempted_at timestamptz;
