ALTER TABLE notifications ADD COLUMN support_ticket_id bigint;
ALTER TABLE notifications ADD CONSTRAINT fk_notifications_support_ticket
  FOREIGN KEY (support_ticket_id) REFERENCES support_tickets(id) ON DELETE SET NULL;
