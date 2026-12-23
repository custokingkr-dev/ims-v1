# WhatsApp bulk-template request example

Planning artifact only. This is not read by the application or sent by a command. Replace placeholders only after the operational integration and approved sender/template are ready; see [setup and remaining work](whatsapp-date-alerts.md).

```json
{
  "integrated_number": "<registered-sender-with-country-code>",
  "content_type": "template",
  "payload": {
    "type": "template",
    "template": {
      "name": "workflow_target_date_changed_v1",
      "language": { "code": "en", "policy": "deterministic" },
      "to_and_components": [
        {
          "to": ["<authorized-recipient-with-country-code>"],
          "components": {
            "body_1": { "type": "text", "value": "BB-SYNTHETIC-001" },
            "body_2": { "type": "text", "value": "Synthetic School" },
            "body_3": { "type": "text", "value": "Production Planning" },
            "body_4": { "type": "text", "value": "18 December 2026" },
            "body_5": { "type": "text", "value": "20 December 2026" },
            "body_6": { "type": "text", "value": "Synthetic Operator" }
          }
        }
      ]
    }
  }
}
```
