-- Member 10: recipient updates go by email instead of SMS. The sender gives the recipient's email when ticking
-- the updates; nothing is sent without a tick.
ALTER TABLE recipient_alerts ADD COLUMN IF NOT EXISTS recipient_email VARCHAR(254);
ALTER TABLE recipient_notifications ADD COLUMN IF NOT EXISTS email TEXT;
ALTER TABLE recipient_notifications ALTER COLUMN phone DROP NOT NULL;
