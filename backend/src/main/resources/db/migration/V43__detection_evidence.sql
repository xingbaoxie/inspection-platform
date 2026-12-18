ALTER TABLE detection_runs ADD COLUMN raw_result_json LONGTEXT;
ALTER TABLE detection_runs ADD COLUMN input_storage_key VARCHAR(500);
