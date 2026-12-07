-- Prompt 33: English becomes a third INTERFACE language (app_user.language = 'en').
-- Interface only: printed documents (company.document_language: FR / AR / BILINGUAL) and the Excel exports stay
-- French / Arabic; wherever the backend uses the user's language and only French / Arabic exist, 'en' falls back
-- to French. The CHECK of V1 was unnamed: PostgreSQL named it app_user_language_check.
ALTER TABLE app_user DROP CONSTRAINT app_user_language_check;
ALTER TABLE app_user ADD CONSTRAINT app_user_language_check CHECK (language IN ('fr', 'ar', 'en'));
