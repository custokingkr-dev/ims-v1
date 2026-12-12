# 13 December notebook, bill-book and belt corrections

## Evidence and authorization

Baseline dev `333412ce12df5be2719795e4075481a03278e31f`; latest serving application `a31561812acbbada2655f8c1a40870a3c1038c15`. The primary `.vscode/settings.json` edit is excluded. The user requested the updated proposal and explicitly confirmed **Notebook Binder only** for non-customized notebook planning. Earlier dev-only publication/deployment and synthetic hosted acceptance authorizations persist; no production promotion or live messaging.

Source: [proposal](https://docs.google.com/document/d/1x_x71765zkNGhFNrlfXSmb6uNSOVRilBy_tYwW9ALg0/edit?usp=sharing), section **13-12-26 00:59**. Current public text SHA-256 `969a0e6599be7c0515988e942eda74bb9ce58104b86089ec83c792380bbc40c0`. Private capture: `artifacts/proposed-changes-2026-12-13-20261212T204033Z/`; its ten new-section screenshots (32–41) were inspected. Earlier images were exported at different resolutions; do not claim byte/pixel equivalence for those images.

## Notebook deliverable

- Non-customized path: **1 Order Details → 5 Production Planning → 10 Production Follow-up → 11 Validation Count → 12 Delivery & Invoicing**. Customized notebooks retain all twelve stages and current OSA-only final notebook QC authority.
- Non-customized Planning requires only BINDERS. Checklist: `NOTEBOOK ORDER SHARED WITH BINDER`, `CHECKED AVAILABILITY OF NOTEBOOKS`, `CHECKED AVAILABILITY OF PAPER`. OSA selection authority remains.
- Remove only the highlighted first Production Follow-up item, `CONFIRMED RECEIVING THE TITLE`; retain Folding of Title through Packing. Use new checklist keys so stale indices cannot silently attest different work.
- Apply to new and existing open standard notebook workflows. Preserve completed/cancelled orders and all previously recorded evidence. Existing open orders in stages 6–9 advance to 10 with a fresh stage-10 clock using the configured school/default SLA, retained assignment, version increment, audited transition and owner-status relay. No stage is falsely marked completed.
- Retain superseded stage rows using retirement metadata on the existing step table. Repository path/list/count/active queries exclude retired rows; active uniqueness excludes them. Closed historical orders retain their original path, including when reopened; persisted visible rows determine that historical extent. Template resolution and browser caching must distinguish customization and the historical path; presentation parameters never override owner authorization or persisted path.

## Bill-book deliverable

- Add Custom to PAGES and a companion positive INTEGER `PAGES_CUSTOM`, matching existing custom-slip validation. Preserve fixed choices and frozen historical forms; ignore obsolete hidden custom input after switching to a fixed choice. The saved summary/header/table must resolve the actual custom page count. Do not repurpose generic line `pageCount`.
- Production Follow-up: `PAPER PROCURED`, `PAPER SENT FOR PRINTING`, `COMPLETION OF PRINTING`, `BINDING COMPLETED`, with optional per-item comments as shown. Use existing typed fields and checklist mechanisms.
- Final Approval: `Verified the order of first page and copy pages`, `Verified the numbering in bill books`, `Verified the size of bill books`, `Verified the Perforation`. Keep final notes/internal approval and current role rules.
- New checklist keys preserve previous data. Migrate only semantically identical ticks (old Printing completed → new Completion of Printing); broader old assertions do not imply the new specific checks. Preserve terminal states and existing audit history. Current invalidation rules must require fresh approval when open final evidence changes.

## Belt deliverable

- Production Follow-up, BELTS only: `BUCKLE DESIGN PRINTED`, `NIWAR PRINTED`, `BUCKLE READY FOR STITCHING`, `STITCHING COMPLETED`, `PACKED`; separate key, no reinterpretation of generic indices. Ties and other GENERAL products retain their own behavior.
- Current source and authenticated hosted template read already expose tabular intake, no PDF field/gate, and school WhatsApp group in QC. The screenshot reports `orderPdfLink is not a field of Order Details`; its exact browser/deployment cause is unverified. Reproduce through the actual generated client/browser boundary before changing code. Verify a fresh browser uses the category-specific template and can save/complete owned belt intake without sending `orderPdfLink`.
- Reuse existing school-group resolution and safe links. Missing configured groups remain explicitly unavailable; no automatic WhatsApp send.

## Implementation and verification

Extend current templates/effective policy, existing catalog option/typed-value rules, and existing repository/API/browser consumers. No new service, dependency, workflow definition ID, scheduler, provider or general redesign. New migrations follow installed versions: workflow V27 (notebooks), V28 (bill-books), V29 (belts), and catalog V43. Use source ranges and targeted tests before broad affected-owner checks; check installed APIs/types before using them.

Test populated path retirement and transition clocks, terminal/customized preservation, optimistic conflicts/stale checklist keys, category/customization cache isolation, custom integers/missing/fractional/overflow/hidden values, fixed historical snapshots, approval invalidation and belt completion. Then affected-owner full suites, generated contracts/inventory, role/migration audits, frontend build/browser, one whole-branch review, scoped CI, dev release and synthetic hosted acceptance. Keep Meta sending DISABLED and production unchanged. Update codebase notes/index with source and observed release evidence, preserve private artifacts, sync primary and remove only owned merged worktree.
