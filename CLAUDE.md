# 123Map

## Agent skills

### Issue tracker

Issues live as local markdown files under `.scratch/<feature>/`. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default roles (needs-triage, needs-info, ready-for-agent, ready-for-human, wontfix), recorded as a `Status:` line. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: `GLOSSARY.md` and `docs/adr/` at the repo root, created when needed. See `docs/agents/domain.md`.

## Working in this repo

- **Build only in Docker:** `docker compose -p 123map run --rm build ./gradlew test lint assembleDebug --continue -q`. To run focused tests, use `:app:testDebugUnitTest --tests '*Name*'`. Results are in `app/build/test-results/testDebugUnitTest/TEST-*.xml`.
- **Strings:** English in `values/` is the default, and Indonesian goes in `values-in/`. Every string needs both.
- **Never commit:** `keystore.properties`, `keystore/`, real survey data, NTRIP credentials.
- **Releases:** see `docs/RELEASING.md`. The roadmap is in `docs/ROADMAP.md`.
