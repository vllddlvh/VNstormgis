CREATE TABLE chat_daily_quota (
    quota_date date PRIMARY KEY,
    questions integer NOT NULL CHECK (questions > 0)
);
