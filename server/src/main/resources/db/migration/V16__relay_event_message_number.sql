ALTER TABLE relay_event ADD COLUMN message_number BIGINT;

CREATE UNIQUE INDEX relay_event_message_idx
    ON relay_event (device_id, relay_number, time, message_number)
    WHERE message_number IS NOT NULL;
