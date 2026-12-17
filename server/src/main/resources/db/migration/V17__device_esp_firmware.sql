ALTER TABLE device
    ADD COLUMN main_esp_id bigint,
    ADD COLUMN main_firmware_version bigint,
    ADD COLUMN sub_esp_id bigint,
    ADD COLUMN sub_firmware_version bigint;
