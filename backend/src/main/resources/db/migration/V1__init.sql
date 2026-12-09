-- TechPulse AI initial schema (PostgreSQL 15+ / Neon)

CREATE TABLE users (
    id              BIGSERIAL PRIMARY KEY,
    firebase_uid    TEXT NOT NULL UNIQUE,
    email           TEXT,
    display_name    TEXT,
    is_admin        BOOLEAN NOT NULL DEFAULT FALSE,
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_login_at   TIMESTAMPTZ
);

CREATE TABLE user_preferences (
    user_id     BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    data        JSONB NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE devices (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    fcm_token       TEXT NOT NULL UNIQUE,
    platform        TEXT NOT NULL DEFAULT 'android',
    app_version     TEXT,
    device_name     TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    invalidated_at  TIMESTAMPTZ,
    invalid_reason  TEXT
);
CREATE INDEX devices_user_active ON devices(user_id) WHERE invalidated_at IS NULL;

CREATE TABLE categories (
    slug        TEXT PRIMARY KEY,
    name        TEXT NOT NULL,
    description TEXT,
    sort_order  INT NOT NULL DEFAULT 0
);

CREATE TABLE companies (
    id          BIGSERIAL PRIMARY KEY,
    slug        TEXT NOT NULL UNIQUE,
    name        TEXT NOT NULL,
    website     TEXT,
    enabled     BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE sources (
    id                      BIGSERIAL PRIMARY KEY,
    slug                    TEXT NOT NULL UNIQUE,
    name                    TEXT NOT NULL,
    company_id              BIGINT REFERENCES companies(id) ON DELETE SET NULL,
    category                TEXT NOT NULL REFERENCES categories(slug),
    kind                    TEXT NOT NULL,
    url                     TEXT NOT NULL,
    config                  JSONB NOT NULL DEFAULT '{}'::jsonb,
    fetch_interval_minutes  INT NOT NULL DEFAULT 60 CHECK (fetch_interval_minutes >= 5),
    trust_level             SMALLINT NOT NULL DEFAULT 3 CHECK (trust_level BETWEEN 1 AND 3),
    enabled                 BOOLEAN NOT NULL DEFAULT TRUE,
    etag                    TEXT,
    last_modified           TEXT,
    cursor                  JSONB,
    last_fetched_at         TIMESTAMPTZ,
    last_success_at         TIMESTAMPTZ,
    next_fetch_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    consecutive_failures    INT NOT NULL DEFAULT 0,
    health                  TEXT NOT NULL DEFAULT 'unknown',
    last_error              TEXT,
    lease_owner             TEXT,
    lease_until             TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX sources_due ON sources(next_fetch_at) WHERE enabled;

CREATE TABLE fetch_logs (
    id              BIGSERIAL PRIMARY KEY,
    source_id       BIGINT NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
    started_at      TIMESTAMPTZ NOT NULL,
    finished_at     TIMESTAMPTZ NOT NULL,
    status          TEXT NOT NULL,           -- success | not_modified | error
    http_status     INT,
    items_seen      INT NOT NULL DEFAULT 0,
    items_new       INT NOT NULL DEFAULT 0,
    error           TEXT,
    duration_ms     INT NOT NULL DEFAULT 0
);
CREATE INDEX fetch_logs_source_time ON fetch_logs(source_id, started_at DESC);

CREATE TABLE items (
    id                  BIGSERIAL PRIMARY KEY,
    source_id           BIGINT NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
    kind                TEXT NOT NULL,              -- update | job
    title               TEXT NOT NULL,
    company             TEXT,
    category            TEXT NOT NULL,
    summary             TEXT NOT NULL,
    highlights          JSONB NOT NULL DEFAULT '[]'::jsonb,
    why_it_matters      TEXT,
    skills              JSONB NOT NULL DEFAULT '[]'::jsonb,
    recommended_action  TEXT,
    source_url          TEXT NOT NULL,
    canonical_url       TEXT NOT NULL,
    content_hash        TEXT NOT NULL,
    title_norm          TEXT NOT NULL,
    published_at        TIMESTAMPTZ,
    importance          INT NOT NULL DEFAULT 50,
    ai_generated        BOOLEAN NOT NULL DEFAULT FALSE,
    ai_provider         TEXT,
    ai_model            TEXT,
    cluster_id          BIGINT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX items_created ON items(created_at DESC);
CREATE INDEX items_canonical_url ON items(canonical_url);
CREATE INDEX items_content_hash ON items(content_hash);

CREATE TABLE raw_items (
    id              BIGSERIAL PRIMARY KEY,
    source_id       BIGINT NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
    external_id     TEXT NOT NULL,
    kind            TEXT NOT NULL DEFAULT 'update',
    url             TEXT,
    title           TEXT NOT NULL,
    content         TEXT,
    author          TEXT,
    published_at    TIMESTAMPTZ,
    payload         JSONB,
    content_hash    TEXT NOT NULL,
    fetched_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    status          TEXT NOT NULL DEFAULT 'pending',  -- pending | processed | duplicate | rejected | failed
    status_reason   TEXT,
    attempts        INT NOT NULL DEFAULT 0,
    lease_until     TIMESTAMPTZ,
    item_id         BIGINT REFERENCES items(id) ON DELETE SET NULL,
    UNIQUE (source_id, external_id)
);
CREATE INDEX raw_items_pending ON raw_items(fetched_at) WHERE status = 'pending';

CREATE TABLE jobs (
    item_id                 BIGINT PRIMARY KEY REFERENCES items(id) ON DELETE CASCADE,
    source_id               BIGINT NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
    official_job_id         TEXT NOT NULL,
    company                 TEXT,
    title                   TEXT NOT NULL,
    location                TEXT,
    work_mode               TEXT,          -- remote | hybrid | onsite | NULL (unknown)
    employment_type         TEXT,
    experience              TEXT,          -- verbatim snippet when stated
    min_experience_years    INT,
    level                   TEXT,          -- internship | entry | senior | NULL
    eligibility             TEXT,
    required_skills         JSONB NOT NULL DEFAULT '[]'::jsonb,
    deadline                DATE,
    apply_url               TEXT,
    status                  TEXT NOT NULL DEFAULT 'open',  -- open | closed
    first_seen_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_at               TIMESTAMPTZ,
    UNIQUE (source_id, official_job_id)
);

CREATE SEQUENCE notification_change_seq;

CREATE TABLE notifications (
    id                  BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    item_id             BIGINT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
    title               TEXT NOT NULL,
    body                TEXT NOT NULL,
    category            TEXT NOT NULL,
    priority            TEXT NOT NULL,     -- critical | high | normal | low
    relevance           INT NOT NULL,
    push_status         TEXT NOT NULL,     -- queued | suppressed | none
    push_reason         TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at             TIMESTAMPTZ,
    read_state_at       TIMESTAMPTZ,       -- client timestamp of the last read/unread change (LWW)
    bookmarked_at       TIMESTAMPTZ,
    bookmark_state_at   TIMESTAMPTZ,
    change_seq          BIGINT NOT NULL DEFAULT nextval('notification_change_seq'),
    UNIQUE (user_id, item_id)
);
CREATE INDEX notifications_user_seq ON notifications(user_id, change_seq);
CREATE INDEX notifications_user_created ON notifications(user_id, created_at DESC, id DESC);

CREATE TABLE notification_deliveries (
    id                  BIGSERIAL PRIMARY KEY,
    notification_id     BIGINT NOT NULL REFERENCES notifications(id) ON DELETE CASCADE,
    device_id           BIGINT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    status              TEXT NOT NULL DEFAULT 'pending',  -- pending | sent | delivered | dead | cancelled
    attempts            INT NOT NULL DEFAULT 0,
    next_attempt_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    lease_until         TIMESTAMPTZ,
    last_error          TEXT,
    fcm_message_id      TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at             TIMESTAMPTZ,
    delivered_at        TIMESTAMPTZ,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (notification_id, device_id)
);
CREATE INDEX deliveries_due ON notification_deliveries(next_attempt_at) WHERE status = 'pending';

CREATE TABLE delivery_attempts (
    id              BIGSERIAL PRIMARY KEY,
    delivery_id     BIGINT NOT NULL REFERENCES notification_deliveries(id) ON DELETE CASCADE,
    attempted_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    outcome         TEXT NOT NULL,       -- success | invalid_token | retryable | fatal
    error_code      TEXT,
    error           TEXT
);
CREATE INDEX delivery_attempts_delivery ON delivery_attempts(delivery_id);

CREATE TABLE ai_usage (
    id              BIGSERIAL PRIMARY KEY,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    provider        TEXT NOT NULL,
    model           TEXT NOT NULL,
    purpose         TEXT NOT NULL,
    input_tokens    INT NOT NULL DEFAULT 0,
    output_tokens   INT NOT NULL DEFAULT 0,
    cost_usd        NUMERIC(12, 6) NOT NULL DEFAULT 0,
    success         BOOLEAN NOT NULL,
    error           TEXT
);
CREATE INDEX ai_usage_time ON ai_usage(created_at);

INSERT INTO categories (slug, name, description, sort_order) VALUES
  ('ai',            'Artificial Intelligence', 'Models, AI products and AI company news', 10),
  ('tech_companies','Tech Companies',          'Announcements from major technology companies', 20),
  ('software_dev',  'Software Development',    'Languages, frameworks, developer tooling and platforms', 30),
  ('cloud',         'Cloud Computing',         'Cloud provider launches and changes', 40),
  ('security',      'Cybersecurity',           'Advisories, exploited vulnerabilities and security news', 50),
  ('open_source',   'Open Source Releases',    'Releases and changelogs of open-source projects', 60),
  ('jobs',          'Jobs',                    'Full-time openings', 70),
  ('internships',   'Internships',             'Internships and graduate programs', 80),
  ('research',      'Research Papers',         'Research publications', 90),
  ('certifications','Certifications',          'Certifications and training programs', 100),
  ('hackathons',    'Hackathons',              'Hackathons and developer competitions', 110),
  ('skills',        'Emerging Skills',         'Emerging technical skills and learning resources', 120);
