-- Supplied 11 December category labels. Existing internal codes, memberships and saved selections are immutable references.
-- Only the five unmatched original seeds are archived; custom categories are left as they are.
WITH supplied(code, name, position) AS (VALUES
    ('DIGITAL_PRINTING', 'DIGITAL PRINTING', 1),
    ('FLEX_PRINTERS', 'FLEX', 2),
    ('DIGITAL_PRINTERS', 'DIGITAL PRINTERS', 3),
    ('TROPHIES_MEDALS', 'TROPHY/MEDALS', 4),
    ('CAPS', 'CAPS', 5),
    ('REGULAR_UNIFORM_FABRIC', 'REGULAR UNIFORM FABRIC', 6),
    ('STATIONARY', 'STATIONARY', 7),
    ('ID_CARDS', 'ID CARDS', 8),
    ('TAILOR', 'TAILOR', 9),
    ('TIE_BELT', 'TIE/BELT', 10),
    ('BILL_BOOK_MAKERS', 'BILL BOOKS', 11),
    ('SINGLE_COLOR_OFFSET', 'SINGLE COLOR OFFSET', 12),
    ('FLUTE_BOARD_MAKERS', 'FLUTE BOARDS', 13),
    ('BINDERS', 'NOTEBOOK BINDER', 14),
    ('COSTUMES', 'COSTUMES', 15),
    ('TWO_WHEELER_SCOOTY_KOLKATA', 'TWO WHEELER SCOOTY KOLKATA', 16),
    ('TAXY_KOLKATA', 'TAXY KOLKATA', 17),
    ('PHOTOGRAPHER', 'PHOTOGRAPHER', 18),
    ('TRANSPORTER', 'TRANSPORTER', 19),
    ('HYD_READYMADE', 'HYD READYMADE', 20),
    ('FABRIC_DISTRIBUTER', 'FABRIC DISTRIBUTER', 21),
    ('BOARD_SUPPLIERS', 'DUPLEX BOARD', 22),
    ('LAMINATION_VENDORS', 'LAMINATION', 23),
    ('PAPER', 'PAPER', 24),
    ('OFFSET_PRINTERS', 'OFFSET PRINTER', 25),
    ('DUPLEX_BOARDS', 'DUPLEX BOARDS', 26),
    ('LASER_PRINTING', 'LASER PRINTING', 27),
    ('PHOTO_PAPER_PRINTERS', 'PHOTOPAPER PRINTING', 28),
    ('BATCH_MAKERS', 'BATCH', 29),
    ('FILE_MAKERS', 'FILES', 30),
    ('SINGLE_COLOR_PRINTER', 'SINGLE COLOR PRINTER', 31)
)
INSERT INTO workflow.workflow_vendor_categories (code, name, sort_order)
SELECT code, name, position FROM supplied
ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name, sort_order = EXCLUDED.sort_order, updated_at = now();

UPDATE workflow.workflow_vendor_categories
SET active = false, sort_order = CASE code
    WHEN 'SASHES' THEN 32 WHEN 'DIARIES' THEN 33 WHEN 'FLAPS' THEN 34 WHEN 'GIFTING' THEN 35 WHEN 'NON_WOVEN_BAGS' THEN 36 END,
    updated_at = now()
WHERE code IN ('SASHES', 'DIARIES', 'FLAPS', 'GIFTING', 'NON_WOVEN_BAGS');
