-- Push tokenləri: platforma (veb / Android / iOS) və cihaz identifikatoru.
-- Platformaya görə mesaj formatı fərqlidir: veb — yalnız data (service worker göstərir),
-- mobil — notification + data (tətbiq bağlı olsa da sistem göstərir).
ALTER TABLE push_token ADD COLUMN platform  VARCHAR(10)  NOT NULL DEFAULT 'WEB' CHECK (platform IN ('WEB', 'ANDROID', 'IOS'));
ALTER TABLE push_token ADD COLUMN device_id VARCHAR(200);

-- Eyni cihazın köhnə tokenini tapmaq üçün (token yenilənəndə köhnəsi silinir)
CREATE INDEX push_token_device_idx ON push_token (recipient_type, recipient_id, device_id) WHERE device_id IS NOT NULL;
