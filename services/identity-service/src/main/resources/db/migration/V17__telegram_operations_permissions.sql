-- A separate operational messaging capability; no account creation or promotion.
INSERT INTO identity.permissions(code,description,created_at) VALUES
 ('telegram:read','Read permitted Telegram destinations and own messages',now()),
 ('telegram:send','Send and schedule messages to permitted Telegram destinations',now()),
 ('telegram:manage','Manage the company Telegram bot, destinations and access',now())
ON CONFLICT(code) DO UPDATE SET description=EXCLUDED.description;
INSERT INTO identity.role_permissions(role_id,permission_id)
SELECT r.id,p.id FROM identity.roles r CROSS JOIN identity.permissions p
WHERE (r.name='OPERATIONS' AND p.code IN ('telegram:read','telegram:send'))
   OR (r.name='OPERATOR_SUPERADMIN' AND p.code IN ('telegram:read','telegram:send','telegram:manage'))
ON CONFLICT DO NOTHING;
