# Order export fonts

Unmodified static regular Noto fonts, pinned to the commit and SHA-256 values in `provenance.json`. `OFL.txt` contains their copyright and SIL Open Font License 1.1. They are embedded into generated PDFs; no font is downloaded at runtime.

The bundled faces cover Latin/Greek/Cyrillic and Devanagari, Telugu, Tamil, Kannada, Malayalam, Bengali, Gujarati, Gurmukhi and Oriya characters. `OrderExportFonts.text` refuses an unsupported code point instead of silently dropping saved information; the user can export Excel for such text. Font coverage is not a claim of complete world-script or emoji support.
