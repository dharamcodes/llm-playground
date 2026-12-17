# Resume Deep-Analysis CLI (`cli/`)

A **non-blocking, native-terminal CLI** powered by **Bruno CLI (`bru run`)**. Every command runs once, prints only the concise color-coded output you need, and immediately returns you to your native `zsh`/`bash` prompt — never trapping or hanging your terminal.

- **Zero pip installs**: Pure Python 3 stdlib + Bruno CLI (`bru`).
- **Native terminal env vars**: Sourcing [init.sh](./init.sh) stores your active session directly in terminal environment variables (`RESUME_CLI_USER`, `RESUME_CLI_URL`, `RESUME_CLI_PROFILE`, `RESUME_CLI_JD`, `RESUME_CLI_JD_URL`) and exposes native single-word commands (`login`, `jd`, `submit`, `show`, `status`, `list`, `config`, `health`, `rag-stats`).
- **Public JD Link Extraction**: Paste any public LinkedIn job link or company career page URL (Greenhouse, Lever, Ashby, Workday, or generic career sites) into `jd <url>`, `submit --jd-url <url>`, or right at the `add JD :: ` prompt.
- **Per-user saved config**: Persists each user's `username`, `profile`, `JD`, and `jdSourceUrl` in `cli/.resume-cli-config.json` (gitignored).

---

## Quick Start (Native Terminal)

Load the commands once in your terminal:

```zsh
source cli/init.sh --url http://localhost:8080
```

What happens:
1. Prompts `add username :: `.
2. If config exists for that user, displays it at the top and asks `Replace saved config for '<username>'? [y/N] :: `. Otherwise prompts `add profile :: ` and `add JD (paste text or public job URL, Enter to skip) :: ` — pasting a LinkedIn or company career link automatically extracts the JD and saves it.
3. Exports `RESUME_CLI_USER`, `RESUME_CLI_URL`, `RESUME_CLI_PROFILE`, and `RESUME_CLI_JD` into your native terminal.
4. Prompts `add resume path for analysis (PDF/DOCX/TXT, or Enter to skip) :: ` — submits immediately (if given) and **returns straight to your native shell prompt**.

Now run single-word commands natively whenever you need them:

```zsh
# Extract JD from a public LinkedIn or company career page and save to active config + $RESUME_CLI_JD
jd https://www.linkedin.com/jobs/view/1234567890/
# Preview full extracted JD without overwriting saved config:
jd https://boards.greenhouse.io/company/jobs/12345 --full --no-save

# Submit a resume (uses $RESUME_CLI_USER, $RESUME_CLI_PROFILE, $RESUME_CLI_JD)
submit --resume bruno/fixtures/sample-resume.pdf
# Submit with an on-the-fly public job link (also works with --jd https://...):
submit --resume bruno/fixtures/sample-resume.pdf --jd-url https://jobs.lever.co/company/abc-123
# Compact form also works:
submit --resume/path/to/resume.pdf

# Check color-coded status (and full scorecard + suggestions once SUCCESS)
show --resumeId RES-00000002

# Check compact 4-step status table only
status --resumeId RES-00000002

# List all resumes for your user in a color-coded table
list --all

# View or rewrite saved config (updates terminal env vars too)
config
config --rewrite

# Switch user (shows their saved config, lets you replace, asks for resume)
login
login user-other-02

# Check API server & Bruno CLI health
health

# Clear session env vars from terminal
resume-logout
```

*(You can also run any command directly without sourcing via `./cli/resume-cli --url http://localhost:8080 --user-id user-dharam-01 list --all`.)*

---

## Color Legend

| Root `state` | Display | Meaning |
| :--- | :--- | :--- |
| `PENDING` | `● PENDING` (amber) | Uploaded & validated; queued |
| `ANALYSING` | `◐ ANALYSING` (teal) | Executing steps 1–4 |
| `SUCCESS` | `✔ SUCCESS` (emerald) | Complete; full analysis ready |
| `ERRORED` | `✖ ERRORED` (coral red) | Pipeline failed (`failureCode` shown) |

| Step Status | Display |
| :--- | :--- |
| `PENDING` | `○ PENDING` (muted) |
| `IN_PROGRESS` | `▶ IN_PROGRESS` (amber) |
| `COMPLETED` | `✔ COMPLETED` (emerald) |
| `FAILED` | `✖ FAILED` (coral red) |
