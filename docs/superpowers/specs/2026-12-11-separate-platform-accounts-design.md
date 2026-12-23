# Separate Superadmin and Operator Superadmin accounts

The user's correction on 2026-12-11 is the requirement: these are separate credentials, logins and primary roles, and Superadmin can create an Operator Superadmin. This supersedes the earlier bootstrap-account conversion in the 2026-12-10 design. Baseline: `0765dff24df90136b64936f5bad9bb4bf6ee7c3f`.

Use separate user records with unique normalized emails, independent password hashes and sessions through the existing sign-in page. Creation must never change the creator's role, password, assignments or session. Keep Superadmin's three order panels and add a header action, **Create Operator Superadmin**, using the current Modal and form styling. It collects full name, email, password/confirmation and reason; confirmation stays client-side. No password persistence, automatic sign-in or provider delivery.

Reuse `POST /api/v1/users/provisioning/platform/operator-superadmin` and its transactional repository. Give Superadmin the narrow `operator-superadmin:create` permission through forward Identity migration V14; add only this permission to its primary-role ceiling and only this POST to the gateway boundary. Do not grant general user creation/directory/administration. Duplicate emails remain 409 and validation remains server-authoritative. An uncertain response must be reported as unconfirmed, with no automatic retry or success claim.

The user explicitly chose **Only Superadmin** for creation authority. Operator Superadmin must receive 403 even with a stale `user:create` or newly assigned creation grant. V14 grants `operator-superadmin:create` only to SUPERADMIN; the endpoint also requires that exact primary role.

Protect the Superadmin account and reserved platform-role definitions from operational user administration. Operator Superadmin must not acquire Superadmin credentials or change its primary role through generic user/password/role endpoints. Ordinary school/operator provisioning and assignment remain available with their existing grants.

The dev correction restores existing principal ID 1 / `superadmin@custoking.com` to SUPERADMIN without changing its password. Record exact state before a bounded audited change and revoke old sessions. Permanent Operator Superadmin accounts are created with their own chosen credentials through the new action. Hosted acceptance uses a separate owned synthetic Operator Superadmin and independent sessions; the fixture is disabled and logout verified. Production is outside the authorized scope.

The chosen approach reuses the current user/auth/provisioning model. Role-switching or reusing the Superadmin's credentials would contradict the correction; separate authentication stacks would duplicate the existing login/session protections without improving account separation.
