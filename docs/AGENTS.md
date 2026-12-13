# docs

## Purpose

The project's canon: verified status records, binding feature plans, and the owner guide.

## Ownership

Plan docs are binding contracts written by a loop's Phase 0 and cold-checked by a verifier before any code. Status/Guide edits accompany verified releases.

## Local Contracts

- **Plan docs** (`VAULT_PLAN.md`, `SKILLS_PHONE_PLAN.md`, `CHAT_UX_PLAN.md`, `ANSWER_CLASSIFIER_PLAN.md`, `MOBILE_SPRINT_PLAN.md`, `MOBILE_UX_PLAN.md`): house style = numbered sections, locked decisions with rationale, exact route/UI contracts, work-item tables with stable IDs, gates/DoD, operational cautions. **Item IDs are never renumbered**; later plans own fresh ranges (HW-1…8 → MOBILE_UX_PLAN §7; HW-9…19 → VAULT_PLAN §12; HW-20…22 → SKILLS_PHONE_PLAN §9).
- **STATUS.md**: dated "Added" sections with an Area | Evidence table — every claim pairs a file/function name with live verification evidence.
- **OWNER_GUIDE.md**: owner-voice, step-by-step, no jargon; note privacy-relevant behavior verbatim (e.g. "chat content goes to the model provider for this feature").
- Amendments go through the loop's contract owner and bump `contractRev` in the loop's status file.

## Work Guidance

- Evidence tables: pair code anchors with the verifier report path under `.state/`.
- Never delete superseded sections — annotate and point forward.

## Verification

Cross-reference checks by the loop's cold verifier (anchors, ID ranges, route shapes vs code).

## Child DOX Index

(none — leaf doc)
