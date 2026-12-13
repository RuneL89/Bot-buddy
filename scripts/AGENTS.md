# scripts

## Purpose

Operational scripts: `setup.mjs` (registers MCP servers into the live ZCode CLI config, with backup), and the E2E drivers (`checkout-hardening-e2e.mjs`, `vault-capture-e2e.mjs`) that exercise real flows over stdio/HTTP.

## Ownership

Deterministic Node scripts. `setup.mjs` touches the LIVE ZCode CLI config — edit freely in loops, but running it against the live config is a release-phase action only (it backs up first).

## Local Contracts

- E2E hosts are throwaway: isolated `BOTBUDDY_HOME`, `tailnet.port` pre-seeded OFF 8787 (the desktop app's launch-cleanup kills foreign hosts), stopped and cleaned after.
- E2E credentials are always obviously fake; never target real sites for auth flows — fixture pages on localhost.
- Note: provider config (`~/.zcode/v2/provider_config.json`) resolves via `BOTBUDDY_ZCODE_DIR ?? ~/.zcode` and is INDEPENDENT of `BOTBUDDY_HOME` — throwaway hosts can make real provider calls (e.g. the answer classifier). Don't confuse the two knobs.
- Scripts print EXIT CODE markers; evidence lands under `.state/evidence/`.

## Work Guidance

- Follow the existing driver pattern (boot host → drive stdio/HTTP → assert shapes → clean up); append new checks rather than mutating old ones.

## Verification

Scripts are their own verification — run counts + exit codes are the evidence.

## Child DOX Index

(none — leaf doc)
