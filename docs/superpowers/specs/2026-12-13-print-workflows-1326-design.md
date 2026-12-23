# Printed workflows: 13 December 13:26 requirements

Baseline `f27e531c5f7c2bc2557ccfb2eb2c49b92d43fb45`; serving app `d094b694`. Source is the linked proposal's **13-12-26 13:26** section. Public text SHA-256 `b530a690af4b9e4be16e5dd6a880daec5944070120c2ea5fd52124d7808bdaf8`; ten new screenshots inspected, all earlier 41 image pixel hashes unchanged. Capture is retained privately under `artifacts/proposed-changes-2026-12-13-20261213T083727Z/` in the primary workspace.

## Required behavior

1. FLEX CDR checks: `Design is in same dimensions as order details`, `Fonts clearly visible`, `Artwork is in coreldraw file`. These are human checks; no new upload type or automated file-content assertion is requested.
2. FLEX pre-print QC adds `CHECKED THE REQUIREMENTS OF RIBITS` to its three current checks.
3. FLEX follow-up replaces only index2 with `Checked the required ribits`.
4. FLUTE_BOARDS intake has no school-order PDF control/gate and shows saved dimensions/quantity as a table.
5. Reproduce the reported `orderPdfLink is not a field of Order Details` mismatch, including the All orders entry, and recover a stale template without replaying a write.
6. FLUTE_BOARDS planning uses the same saved height/width/quantity table, including separate lines and explicit missing data.
7. FLUTE_BOARDS follow-up replaces only index2 with `Cutting completed`.
8. STANDEES intake has no school-order PDF control/gate.
9. STANDEES follow-up replaces only index2 with `Pasting completed`.
10. All registered non-notebook workflow categories show saved order tables and no intake PDF control. NOTEBOOKS retains its existing PDF policy. Design-file evidence and upload policies are unchanged.

## Architecture and evidence preservation

- Use existing JSON templates and effective GENERAL category policy. Remove obsolete planning PDF-folder cards where their source control is removed. Keep existing roles, stages, timers and final approvals.
- Current registry has ten managed non-notebook categories: FLIERS, FLEX, BILLBOOKS, CERTIFICATES, FLUTE_BOARDS, REPORT_CARDS, BROCHURES, BELTS, STANDEES, TIES. TROPHIES has ordinary form detail and no registered order workflow; do not enroll a new workflow merely to remove a nonexistent stage control. Unknown future GENERAL categories retain the generic quantity table.
- New keys: `flexCdrChecks`, `flexQcChecks`, `flexFollowUpChecks`, `fluteBoardFollowUpChecks`, `standeeFollowUpChecks`. Existing arrays remain unchanged. FLEX CDR has no exact semantic predecessor. QC maps only old0/1/2; follow-up maps only old0/1/3. New meanings start unchecked. Completed stages keep their status; terminal orders remain byte-for-byte unchanged by migration. Reopening requires current checks.
- Workflow V30 runs in the existing owner job, with explicit transaction-local RLS bypass, bounded locks, optimistic-version bumps and guards against legacy-key rewrites/incomplete new completion during mixed revisions. No path/status callbacks change, so no new relay protocol or status events are needed. Head Approval binds the saved CDR link, not stage3's version; preserve that link/approval evidence.
- Expand bounded `ProductOrderDetails` projections for CERTIFICATES, REPORT_CARDS, BROCHURES and STANDEES from frozen choices/typed attributes. BILLBOOKS keeps its dedicated renderer. Do not parse flattened prose or expose arbitrary attributes/pricing.
- The current Refresh handler reloads only the view, leaving cached templates intact. Force a category/customization-aware template read on explicit Refresh, version conflict and a specifically identified invalid-template-field response. Stop the failed action and require a normal user retry; preserve supported drafts. A failed older cache request must not evict a newer forced read. Test both direct workflow and All orders entry paths.

## Release constraints and acceptance

Dev only; no production promotion, new dependencies or live messaging. Preserve primary `.vscode/settings.json` and other worktrees. Execute inline with one fresh whole-branch reviewer, then scoped CI and automatic dev CD using exact-tree proof. Use owned synthetic hosted fixtures/browser sessions and confirmed cleanup. Save source, test, migration, image/readiness and production-state evidence in the guide; never describe a mocked browser response as hosted execution.
