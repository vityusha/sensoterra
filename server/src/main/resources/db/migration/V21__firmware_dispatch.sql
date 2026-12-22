CREATE TABLE firmware_dispatch (
    device_id bigint PRIMARY KEY REFERENCES device(chip_id) ON DELETE CASCADE
);

CREATE TABLE firmware_download (
    token uuid PRIMARY KEY,
    device_id bigint NOT NULL REFERENCES firmware_dispatch(device_id) ON DELETE CASCADE,
    release_id bigint NOT NULL REFERENCES firmware_release(id),
    UNIQUE (device_id, release_id)
);
