-- Times are milliseconds since 1970 in UTC. Values of tags are JSON.

CREATE TABLE alarms (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  rule_id TEXT NOT NULL,
  type TEXT NOT NULL,
  tag TEXT,
  unit TEXT,
  threshold REAL,
  priority INTEGER NOT NULL,
  message TEXT NOT NULL,
  state TEXT NOT NULL,
  raised_at INTEGER NOT NULL,
  raised_value TEXT,
  activated_at INTEGER NOT NULL,
  occurrences INTEGER NOT NULL,
  normalized_at INTEGER,
  acknowledged_at INTEGER,
  acknowledged_by TEXT,
  acknowledged_comment TEXT,
  closed_at INTEGER,
  notified_at INTEGER,
  escalated_at INTEGER
);

-- Whatever goes wrong, a rule never has two open alarms.
CREATE UNIQUE INDEX alarms_open ON alarms (rule_id) WHERE state <> 'CLOSED';
CREATE INDEX alarms_raised ON alarms (raised_at);
CREATE INDEX alarms_closed ON alarms (closed_at) WHERE closed_at IS NOT NULL;

CREATE TABLE alarm_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  alarm_id INTEGER NOT NULL REFERENCES alarms (id) ON DELETE CASCADE,
  at INTEGER NOT NULL,
  type TEXT NOT NULL,
  state TEXT NOT NULL,
  value TEXT,
  actor TEXT,
  detail TEXT
);

CREATE INDEX alarm_events_alarm ON alarm_events (alarm_id);

CREATE TABLE silences (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  rule_id TEXT NOT NULL,
  reason TEXT NOT NULL,
  created_by TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  ended_at INTEGER,
  ended_by TEXT
);

CREATE INDEX silences_expiry ON silences (expires_at);

-- One row for each notice and channel.
CREATE TABLE notices (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  channel TEXT NOT NULL,
  kind TEXT NOT NULL,
  priority INTEGER NOT NULL,
  alarm_id INTEGER REFERENCES alarms (id) ON DELETE CASCADE,
  summary_id INTEGER REFERENCES notices (id) ON DELETE SET NULL,
  status TEXT NOT NULL,
  body TEXT NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  next_attempt_at INTEGER,
  finished_at INTEGER,
  last_error TEXT
);

CREATE INDEX notices_queue ON notices (channel, status, next_attempt_at);
CREATE INDEX notices_created ON notices (created_at);
CREATE INDEX notices_alarm ON notices (alarm_id);
CREATE INDEX notices_summary ON notices (summary_id);
