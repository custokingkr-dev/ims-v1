"""Check event literals at the reporting outbox writers against Platform's dispatch declarations."""
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SERVICES = ROOT / "services"
APPLICATION = SERVICES / "platform-service/src/main/java/com/custoking/ims/platformservice/application"
EVENT = r"[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+\.v\d+"
EVENT_LITERAL = re.compile(rf"""["']({EVENT})["']""")
OUTBOX_INSERT = re.compile(r"\binsert\s+into\s+(?:\w+\.)?outbox_events\b", re.I)


def published_event_types():
    published = set()
    for owner in ("school-core-service", "operations-service", "billing-service"):
        for path in (SERVICES / owner / "src/main").rglob("*"):
            if path.suffix not in (".java", ".sql"):
                continue
            source = path.read_text(encoding="utf-8")
            if "OutboxWriter" in source or OUTBOX_INSERT.search(source):
                published.update(EVENT_LITERAL.findall(source))
    certification = (ROOT / "load-tests/sql/seed-async-drain-certification.sql").read_text(encoding="utf-8")
    return published | set(EVENT_LITERAL.findall(certification))


class ReportingEventDispositionsTest(unittest.TestCase):
    def test_each_published_type_has_a_reporting_disposition(self):
        processor = (APPLICATION / "ReportingEventInboxProcessor.java").read_text(encoding="utf-8")
        inbox_only = re.search(r"\bINBOX_ONLY\s*=\s*Set\.of\((.*?)\);", processor, re.S)
        self.assertIsNotNone(inbox_only, "Missing explicit inbox-only dispositions")
        classified = set(EVENT_LITERAL.findall(inbox_only.group(1)))
        for path in (APPLICATION / "projection").glob("*.java"):
            source = path.read_text(encoding="utf-8")
            if "implements ReportingEventProjector" not in source:
                continue
            declarations = re.search(r"handledEventTypes\(\)\s*\{\s*return Set\.of\((.*?)\);", source, re.S)
            self.assertIsNotNone(declarations, f"Check the registered event types in {path.name}")
            constants = dict(re.findall(rf'\bString\s+(\w+)\s*=\s*"({EVENT})"\s*;', source))
            for entry in declarations.group(1).split(","):
                entry = entry.strip()
                event = constants.get(entry, entry.strip('"'))
                self.assertRegex(event, rf"^{EVENT}$", f"Unresolved event declaration in {path.name}")
                self.assertNotIn(event, classified, f"Duplicate reporting disposition from {path.name}")
                classified.add(event)
        published = published_event_types()
        self.assertIn("billing.payment-recorded.v1", published, "SQL payment writer was not inspected")
        self.assertIn("academic-year.upserted.v1", published, "SQL migration backfills were not inspected")
        self.assertIn("certification.async-drain.v1", published, "Certification seed was not inspected")
        self.assertEqual(published - classified, set(), "Published events need a projector or an inbox-only disposition")
