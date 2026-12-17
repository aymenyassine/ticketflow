-- Search indexes for the public catalogue. Hibernate's ddl-auto=update does
-- not create indexes, so they live here.
CREATE INDEX idx_event_status_starts ON simple_events (status, starts_at);
CREATE INDEX idx_event_category_status ON simple_events (category_id, status);
