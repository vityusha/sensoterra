ALTER TABLE firmware_release ADD COLUMN withdrawn boolean NOT NULL DEFAULT false;
ALTER TABLE firmware_release ADD COLUMN dispatch_prepared boolean NOT NULL DEFAULT false;

UPDATE firmware_release SET dispatch_prepared = true
WHERE id IN (SELECT release_id FROM firmware_download);
