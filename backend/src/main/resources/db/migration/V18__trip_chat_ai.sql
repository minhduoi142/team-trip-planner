-- Tóm tắt chat bằng AI (docs/sdd-chat-summary.md). Mặc định tắt; chỉ OWNER bật cho chuyến của mình.
ALTER TABLE trips
    ADD COLUMN chat_ai_enabled BOOLEAN NOT NULL DEFAULT FALSE AFTER drive_folder_url;
