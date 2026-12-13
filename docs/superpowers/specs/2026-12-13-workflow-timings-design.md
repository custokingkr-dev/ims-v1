# Category timings and latest uploaded design

Baseline `b2f7beff90cabe189a0fae86af596e246b22a907`; user explicitly requests every category in Time slots, separate customised/non-customised notebook choices, removal of Current Design Preview, and replacement/removal of School Order PDF Link. The user confirmed **independent timings for every category and notebook variant**.

## Intended behavior

- Time-slot choices come from the catalogue, including inactive and unconfigured categories. Notebook-based workflows have customised and non-customised choices; the latter shows its five applicable stages. Categories without a workflow are identified as unconfigured and have no fabricated steps.
- Each category/variant has independent defaults and school overrides. Existing shared values are the starting point. The first scoped write copies that profile's current shared defaults/overrides atomically; later writes cannot affect another profile. Unconfigured profiles continue to read the existing baseline. Legacy definition-only APIs remain a compatibility baseline and cannot alter profiles already configured independently. Existing active deadlines remain fixed; future stage activation uses the chosen profile.
- Remove the sidebar Current Design Preview. Add a Latest uploaded design card in Order Details for every workflow, reusing authenticated design-file reads and existing image/open/download handling. Replace any derived school-PDF planning card too. Select the newest non-superseded upload deterministically, with its filename/type/time; no upload is required merely to complete intake.
- Remove school PDF-link fields, gates, input and save controls across all workflows, including notebooks. Retain previously saved values as historical data; new saves cannot change that retired field. Keep existing design uploads, CDR evidence and approvals.
- Loading, empty and failed asset reads remain distinct. Refresh/upload/removal update the card; old requests and order changes cannot display another order's files.

## Approaches

Dropdown aliases over shared timings were rejected by the user's independence choice. Duplicating workflow definitions per category would disturb existing stage/status/FK identities. Implementation choice: preserve the five definitions and introduce owner-local scoped timing configuration, with one transactional first-write copy. Reuse the existing asset transport rather than introducing another upload or preview provider.

## Constraints and verification

Existing stack and permissions; Operator Superadmin retains workflow setup authority. Dev only, no production promotion or live messaging. Preserve primary settings and unrelated worktrees. Execute inline with one fresh whole-branch reviewer, not implementation agents. Tests cover isolation/default inheritance/school reset/concurrent initialization, actual stage deadlines, category discovery/non-custom path, retired-field behavior, newest asset selection and request races. Reuse exact-head CI proof and automatic CD; hosted acceptance uses owned synthetic accounts/orders and confirmed cleanup. Actual file access remains governed by the existing catalogue owner.

Ruling: use distinct scoped timing routes and a separate scoped school-row DTO, not optional parameters on legacy writes. Older servers ignore unknown query parameters and would otherwise mutate shared configuration. Legacy routes/DTO remain compatible; new routes fail closed during rollout. Configured stage activation also requires a transaction-local timing-aware owner marker, enforced by V31; unchanged active deadlines and historical edits are exempt. This adds five operations and a narrow activation guard.
Observed profile suite: scope3 passed; profile7 failed because seeded shared updated_at may be null. Clone uses COALESCE(updated_at,now()). Test reset truncates both owned config tables; no runtime DELETE RLS policy is added.
