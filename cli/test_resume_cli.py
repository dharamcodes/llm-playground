import io
import os
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, os.path.dirname(__file__))
import jd_extractor  # noqa: E402
import resume_cli  # noqa: E402


class ResumeCliTest(unittest.TestCase):
    def test_ansi_aware_table_alignment_and_badges(self) -> None:
        colors = resume_cli.Colors(enabled=True)
        rows = [
            ["RES-00000001", colors.state_badge("PENDING"), colors.step_badge("IN_PROGRESS")],
            ["RES-00000002", colors.state_badge("ANALYSING"), colors.step_badge("COMPLETED")],
            ["RES-00000003", colors.state_badge("SUCCESS"), colors.score_badge(88)],
            ["RES-00000004", colors.state_badge("ERRORED"), colors.score_badge(55, inverted=True)],
        ]
        table = resume_cli.render_table(["Resume ID", "State", "Detail"], rows, colors)
        visible_widths = {resume_cli.visible_len(line) for line in table.splitlines()}
        self.assertEqual(len(visible_widths), 1)

    def test_compact_flag_normalization(self) -> None:
        self.assertEqual(
            resume_cli.normalize_cli_tokens(["submit", "--resume/path/resume.pdf"]),
            ["submit", "--resume", "/path/resume.pdf"],
        )
        self.assertEqual(
            resume_cli.normalize_cli_tokens(["show", "--resumeIdRES-00000002"]),
            ["show", "--resumeId", "RES-00000002"],
        )
        self.assertEqual(
            resume_cli.normalize_cli_tokens(["show", "--resumeId", "RES-00000002"]),
            ["show", "--resumeId", "RES-00000002"],
        )

    def test_config_save_load_and_bruno_report_parsing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cfg_path = Path(tmp) / "cli-config.json"
            payload = {
                "username": "user-dharam-01",
                "url": "http://localhost:8080",
                "profile": "Staff Backend Engineer",
                "jobDescription": "Java 27, Spring Boot 4, MongoDB",
            }
            resume_cli.save_config(cfg_path, payload)
            loaded = resume_cli.load_config(cfg_path)
            self.assertEqual(loaded, payload)

            # Verify interactive wizard prompts with `add username ... ::`, `add profile ... ::`, `add JD ... ::`
            prompts_seen: list[str] = []

            def fake_input(prompt: str = "") -> str:
                prompts_seen.append(prompt)
                answers = ["user-dharam-02", "Principal Engineer", "Java 27, Kafka"]
                return answers[len(prompts_seen) - 1]

            with patch("builtins.input", side_effect=fake_input), redirect_stdout(io.StringIO()):
                saved = resume_cli.prompt_config_wizard(
                    {}, "http://localhost:8080", cfg_path, resume_cli.Colors(enabled=False)
                )
            self.assertEqual(saved["username"], "user-dharam-02")
            self.assertEqual(saved["profile"], "Principal Engineer")
            self.assertEqual(saved["jobDescription"], "Java 27, Kafka")
            self.assertTrue(prompts_seen[0].startswith("add username"))
            self.assertTrue(prompts_seen[1].startswith("add profile"))
            self.assertTrue(prompts_seen[2].startswith("add JD"))

            # Existing user login shows saved config at top, allows keeping or replacing, then prompts for resume
            buf = io.StringIO()
            with patch("builtins.input", side_effect=["n"]), redirect_stdout(buf):
                kept = resume_cli.login_and_load_user_config(
                    "http://localhost:8080",
                    cfg_path,
                    resume_cli.Colors(enabled=False),
                    preset_user="user-dharam-02",
                )
            self.assertEqual(kept["profile"], "Principal Engineer")
            self.assertIn("Saved Configuration for 'user-dharam-02'", buf.getvalue())

            with (
                patch("builtins.input", side_effect=["y", "Staff Architect", "Go, Kubernetes"]),
                redirect_stdout(io.StringIO()),
            ):
                replaced = resume_cli.login_and_load_user_config(
                    "http://localhost:8080",
                    cfg_path,
                    resume_cli.Colors(enabled=False),
                    preset_user="user-dharam-02",
                )
            self.assertEqual(replaced["profile"], "Staff Architect")
            self.assertEqual(replaced["jobDescription"], "Go, Kubernetes")

            # Prompting for resume submits using saved profile & JD without blocking/watching
            client = resume_cli.BrunoApiClient("http://localhost:8080", user_id="user-dharam-02")
            with (
                patch("builtins.input", side_effect=["/tmp/my.pdf"]),
                patch.object(
                    client,
                    "submit_resume",
                    return_value={"resumeId": "RES-00000010", "state": "PENDING", "status": "UPLOADED"},
                ) as mock_submit,
                redirect_stdout(io.StringIO()),
            ):
                resume_cli.prompt_resume_for_analysis(
                    client, replaced, resume_cli.Colors(enabled=False)
                )
            mock_submit.assert_called_once_with(
                "/tmp/my.pdf", target_role="Staff Architect", job_description="Go, Kubernetes"
            )

            # Shell env export helper writes valid export lines for native terminal sourcing
            export_file = Path(tmp) / "exports.sh"
            resume_cli.write_shell_exports(str(export_file), replaced)
            exported = export_file.read_text(encoding="utf-8")
            self.assertIn("export RESUME_CLI_USER=user-dharam-02", exported)
            self.assertIn("export RESUME_CLI_PROFILE='Staff Architect'", exported)

        client = resume_cli.BrunoApiClient("http://localhost:8080", user_id="user-dharam-01")
        ok = client._extract_response(
            [{"results": [{"response": {"status": 202, "data": {"resumeId": "RES-00000001"}}}]}]
        )
        self.assertEqual(ok["resumeId"], "RES-00000001")

        with self.assertRaises(resume_cli.ApiError) as ctx:
            client._extract_response(
                [
                    {
                        "results": [
                            {
                                "response": {
                                    "status": 403,
                                    "data": {"errorCode": "E0005", "message": "Access denied"},
                                }
                            }
                        ]
                    }
                ]
            )
        self.assertEqual(ctx.exception.status, 403)
        self.assertEqual(ctx.exception.code, "E0005")

        with self.assertRaises(RuntimeError):
            client._extract_response([{"results": [{"error": "connect ECONNREFUSED"}]}])

    def test_single_word_commands_use_saved_config_and_bruno_client(self) -> None:
        colors = resume_cli.Colors(enabled=True)
        client = resume_cli.BrunoApiClient("http://localhost:8080", user_id="user-dharam-01")
        config = {
            "username": "user-dharam-01",
            "url": "http://localhost:8080",
            "profile": "Staff Backend Engineer",
            "jobDescription": "Java 27, MongoDB, Kafka",
        }

        upload_resp = {
            "resumeId": "RES-00000009",
            "userId": "user-dharam-01",
            "fileName": "sample-resume.pdf",
            "state": "PENDING",
            "status": "UPLOADED",
            "submittedAt": "2026-12-17T04:15:00Z",
            "idempotentReuse": False,
        }
        status_resp = {
            "resumeId": "RES-00000009",
            "userId": "user-dharam-01",
            "fileName": "sample-resume.pdf",
            "targetRole": "Staff Backend Engineer",
            "state": "ANALYSING",
            "status": "ANALYZING_HR",
            "progress": {
                "currentStep": 2,
                "totalSteps": 4,
                "percentComplete": 45,
                "message": "Step 2/4 executing: Agent 2 (Gemini) is running HR screening.",
                "steps": [
                    {"step": 1, "stage": "AGENT_1_DEVELOPER_SUBMISSION", "label": "Extract", "status": "COMPLETED"},
                    {"step": 2, "stage": "AGENT_2_HR_SCREENING", "label": "HR", "status": "IN_PROGRESS"},
                    {"step": 3, "stage": "AGENT_3_HIRING_MANAGER_TECHNICAL", "label": "HM", "status": "PENDING"},
                    {"step": 4, "stage": "STAGE_3_RESULT_SYNTHESIS", "label": "Result", "status": "PENDING"},
                ],
            },
            "stageAudits": [],
            "submittedAt": "2026-12-17T04:15:00Z",
        }
        page0 = {
            "userId": "user-dharam-01",
            "page": 0,
            "size": 100,
            "totalElements": 2,
            "totalPages": 2,
            "resumes": [
                {
                    "resumeId": "RES-00000009",
                    "fileName": "sample-resume.pdf",
                    "format": "PDF",
                    "targetRole": "Staff Backend Engineer",
                    "state": "ANALYSING",
                    "status": "ANALYZING_HR",
                    "percentComplete": 45,
                    "submittedAt": "2026-12-17T04:15:00Z",
                }
            ],
        }
        page1 = {
            "userId": "user-dharam-01",
            "page": 1,
            "size": 100,
            "totalElements": 2,
            "totalPages": 2,
            "resumes": [
                {
                    "resumeId": "RES-00000008",
                    "fileName": "older.pdf",
                    "format": "PDF",
                    "targetRole": "Backend Engineer",
                    "state": "SUCCESS",
                    "status": "COMPLETED",
                    "percentComplete": 100,
                    "overallScore": 86,
                    "verdict": "STRONG_HIRE_SIGNAL",
                    "submittedAt": "2026-12-16T10:00:00Z",
                }
            ],
        }

        buf = io.StringIO()
        with tempfile.TemporaryDirectory() as tmp:
            cfg_path = Path(tmp) / "cfg.json"
            with (
                patch.object(client, "submit_resume", return_value=upload_resp) as mock_submit,
                patch.object(client, "get_analysis", return_value=status_resp),
                patch.object(client, "list_resumes", side_effect=[page0, page1]),
                redirect_stdout(buf),
            ):
                resume_cli.execute_command(
                    ["submit", "--resume/tmp/resume.pdf"], client, config, cfg_path, colors
                )
                mock_submit.assert_called_once_with(
                    "/tmp/resume.pdf",
                    target_role="Staff Backend Engineer",
                    job_description="Java 27, MongoDB, Kafka",
                )
                resume_cli.execute_command(
                    ["show", "--resumeId", "RES-00000009"], client, config, cfg_path, colors
                )
                resume_cli.execute_command(["list", "--all"], client, config, cfg_path, colors)
                resume_cli.execute_command(["config"], client, config, cfg_path, colors)

        out = buf.getvalue()
        self.assertIn("RES-00000009", out)
        self.assertIn("RES-00000008", out)
        self.assertIn("ANALYSING", out)
        self.assertIn("SUCCESS", out)

    def test_full_completed_analysis_renders_score_bars_scans_and_optimization_cards(self) -> None:
        colors = resume_cli.Theme(enabled=True)
        completed = {
            "resumeId": "RES-00000011",
            "userId": "user-dharam-01",
            "fileName": "staff-resume.pdf",
            "targetRole": "Staff Backend Engineer",
            "state": "SUCCESS",
            "status": "COMPLETED",
            "overallScore": 87,
            "verdict": "STRONG_HIRE_SIGNAL",
            "progress": {
                "currentStep": 4,
                "totalSteps": 4,
                "percentComplete": 100,
                "message": "All 4 steps completed.",
                "steps": [
                    {"step": 1, "stage": "AGENT_1_DEVELOPER_SUBMISSION", "label": "Extract", "status": "COMPLETED"},
                    {"step": 2, "stage": "AGENT_2_HR_SCREENING", "label": "HR", "status": "COMPLETED"},
                    {"step": 3, "stage": "AGENT_3_HIRING_MANAGER_TECHNICAL", "label": "HM", "status": "COMPLETED"},
                    {"step": 4, "stage": "STAGE_3_RESULT_SYNTHESIS", "label": "Result", "status": "COMPLETED"},
                ],
            },
            "extractedProfile": {
                "candidateName": "Jane Doe",
                "currentTitle": "Senior Backend Engineer",
                "totalYearsExperience": 7,
                "skills": ["Java", "Spring Boot", "Kafka", "MongoDB"],
                "education": ["B.Tech CS"],
                "suggestion": "Add GitHub link in header.",
            },
            "atsScore": {"name": "ATS", "score": 88, "rationale": "Strong", "suggestion": "Add distributed tracing keyword."},
            "aiSlop": {"slopPercentage": 16, "flaggedPhrases": ["fast-paced"], "rationale": "Clean", "suggestion": "Replace filler bullet with metrics."},
            "hrSixSecondScan": {
                "score": 86,
                "firstImpression": "Strong senior trajectory",
                "standoutSignals": ["850ms -> 140ms p99"],
                "redFlags": ["One generic bullet"],
                "suggestion": "Promote Kafka metric to summary.",
            },
            "hiringManagerSixSecondScan": {
                "score": 89,
                "firstImpression": "Authentic production ownership",
                "standoutSignals": ["40k events/sec Kafka"],
                "redFlags": [],
                "suggestion": "Mention mentoring scope.",
            },
            "resumeStructure": {"name": "Resume", "score": 90, "rationale": "Clean", "suggestion": "Group skills by category."},
            "textStructure": {"name": "Text", "score": 85, "rationale": "Crisp", "suggestion": "Lead with active verbs."},
            "impactQuantification": {"name": "XYZ", "score": 86, "rationale": "Quantified", "suggestion": "Add query p95 drop."},
            "technicalCredibility": {"name": "Tech", "score": 88, "rationale": "Deep", "suggestion": "Note cache invalidation trade-off."},
            "skillTraceability": {"name": "Trace", "score": 82, "rationale": "Mostly traced", "suggestion": "Back Terraform with a bullet."},
            "optimizationAreas": [
                {
                    "priority": "P1_HIGH",
                    "area": "AI Slop Reduction",
                    "issue": "One generic filler bullet with a very long explanation that must wrap cleanly inside borders.",
                    "beforeSnippet": "Responsible\nfor\nvarious\nprojects",
                    "suggestedAfterSnippet": "Owned webhook dispatcher handling 500k events/day with 99.98% delivery SLA",
                    "estimatedScoreLift": 6,
                    "suggestion": "Replace generic responsibilities with owned systems and SLAs.",
                }
            ],
        }
        buf = io.StringIO()
        with redirect_stdout(buf):
            resume_cli.print_full_analysis(completed, colors)
        rendered = buf.getvalue()
        self.assertIn("STRONG HIRE", rendered)
        self.assertIn("6-SECOND SCAN EVALUATIONS", rendered)
        self.assertIn("AI Slop Reduction", rendered)
        self.assertIn("╭", rendered)
        self.assertIn("█", rendered)
        # Verify every single table has perfectly aligned left & right borders (no overflow from \n or ANSI!)
        plain = resume_cli.ANSI_RE.sub("", rendered)
        tables = [t for t in plain.split("\n╭") if t.strip()]
        self.assertEqual(len(tables), 6)
        for idx, block in enumerate(tables):
            raw_block = ("╭" + block) if idx > 0 else block
            lines = [line for line in raw_block.splitlines() if line.strip()]
            widths = {len(line) for line in lines}
            self.assertEqual(len(widths), 1, f"Misaligned table widths {widths} in:\n" + "\n".join(lines))

    def test_jd_extractor_json_ld_job_posting_and_truncation(self) -> None:
        html_doc = """
        <html><head>
        <title>Staff Backend Engineer - Stripe</title>
        <script type="application/ld+json">
        {
          "@context": "https://schema.org",
          "@graph": [
            {
              "@type": "JobPosting",
              "title": "Staff Backend Engineer",
              "hiringOrganization": {"@type": "Organization", "name": "Stripe"},
              "jobLocationType": "TELECOMMUTE",
              "jobLocation": {"@type": "Place", "address": {"addressLocality": "Bengaluru", "addressCountry": "IN"}},
              "employmentType": "FULL_TIME",
              "description": "&lt;h2&gt;About the role&lt;/h2&gt;&lt;p&gt;Build resilient distributed payment systems.&lt;/p&gt;&lt;ul&gt;&lt;li&gt;Design high-throughput Java 27 &amp;amp; Kafka microservices.&lt;/li&gt;&lt;li&gt;Own 99.99% availability SLOs.&lt;/li&gt;&lt;/ul&gt;",
              "qualifications": "8+ years of backend architecture experience with Spring Boot and distributed databases."
            }
          ]
        }
        </script>
        </head><body><nav>Sign in</nav><main>Loading...</main></body></html>
        """
        extracted = jd_extractor.extract_jd_from_html(
            html_doc, source_url="https://stripe.com/jobs/listing/staff-backend/12345"
        )
        self.assertEqual(extracted.title, "Staff Backend Engineer")
        self.assertEqual(extracted.company, "Stripe")
        self.assertIn("Remote", extracted.location)
        self.assertIn("Bengaluru, IN", extracted.location)
        self.assertEqual(extracted.extraction_method, "JSON-LD (schema.org/JobPosting)")
        self.assertIn("About the role", extracted.description)
        self.assertIn("- Design high-throughput Java 27 & Kafka microservices.", extracted.description)
        self.assertIn("Qualifications", extracted.description)
        self.assertNotIn("&lt;", extracted.description)

        prompt_text = extracted.to_prompt_text(max_chars=180)
        self.assertLessEqual(len(prompt_text), 180)
        self.assertTrue(prompt_text.startswith("Role: Staff Backend Engineer | Company: Stripe"))

    def test_jd_extractor_linkedin_canonicalization_and_public_markup(self) -> None:
        raw_url = "https://www.linkedin.com/jobs/collections/recommended/?currentJobId=4123456789&trk=abc"
        self.assertEqual(
            jd_extractor.canonicalize_job_url(raw_url),
            "https://www.linkedin.com/jobs/view/4123456789/",
        )
        self.assertEqual(
            jd_extractor.canonicalize_job_url(
                "https://www.linkedin.com/jobs/view/staff-engineer-at-acme-9876543210/?refId=xyz"
            ),
            "https://www.linkedin.com/jobs/view/9876543210/",
        )

        linkedin_html = """
        <html>
          <head><title>Principal Engineer - Acme Corp | LinkedIn</title></head>
          <body>
            <header><a href="/login">Sign in</a></header>
            <h1 class="top-card-layout__title">Principal Software Engineer</h1>
            <a class="topcard__org-name-link">Acme Corp</a>
            <span class="topcard__flavor topcard__flavor--bullet">San Francisco, CA</span>
            <div class="show-more-less-html__markup">
              <h3>What you'll do</h3>
              <ul>
                <li>Architect multi-region event-driven services in Java and MongoDB.</li>
                <li>Lead cross-team technical design reviews and mentor senior engineers.</li>
              </ul>
              <h3>Minimum Qualifications</h3>
              <p>10+ years building low-latency distributed systems at scale.</p>
              <p>Show more</p>
            </div>
            <footer>Privacy Policy</footer>
          </body>
        </html>
        """
        extracted = jd_extractor.extract_jd_from_html(
            linkedin_html, source_url=raw_url
        )
        self.assertEqual(extracted.title, "Principal Software Engineer")
        self.assertEqual(extracted.company, "Acme Corp")
        self.assertEqual(extracted.location, "San Francisco, CA")
        self.assertEqual(extracted.extraction_method, "LinkedIn Public Job Markup")
        self.assertIn("- Architect multi-region event-driven services", extracted.description)
        self.assertNotIn("Show more", extracted.description)
        self.assertNotIn("Privacy Policy", extracted.description)

    def test_jd_extractor_generic_career_page_heuristic_and_guardrails(self) -> None:
        career_html = """
        <html>
          <head>
            <title>Senior Platform Engineer | CloudNova</title>
            <meta property="og:site_name" content="CloudNova" />
          </head>
          <body>
            <nav class="navbar">Home Careers About Sign in</nav>
            <main>
              <h1>Senior Platform Engineer</h1>
              <section class="role-overview">
                <h2>Responsibilities</h2>
                <ul>
                  <li>Build and operate Kubernetes control planes and observability pipelines.</li>
                  <li>Optimize CI/CD latency and reliability across 200+ microservices.</li>
                </ul>
                <h2>Requirements</h2>
                <ul>
                  <li>6+ years with Java, Go, Kubernetes, Terraform, and distributed storage.</li>
                  <li>Deep understanding of SLOs, incident response, and zero-downtime deploys.</li>
                </ul>
                <p>Apply now</p>
              </section>
            </main>
            <footer>Copyright CloudNova</footer>
          </body>
        </html>
        """
        extracted = jd_extractor.extract_jd_from_html(
            career_html, source_url="https://careers.cloudnova.io/jobs/senior-platform"
        )
        self.assertEqual(extracted.title, "Senior Platform Engineer")
        self.assertEqual(extracted.company, "CloudNova")
        self.assertIn("Build and operate Kubernetes control planes", extracted.description)
        self.assertNotIn("Copyright CloudNova", extracted.description)
        self.assertNotIn("Apply now", extracted.description)

        # Blocked / CAPTCHA / JS-only page raises clear JdExtractionError without bypassing
        captcha_html = "<html><head><title>Just a moment...</title></head><body><p>Please verify you are human (cf-challenge).</p></body></html>"
        with self.assertRaises(jd_extractor.JdExtractionError) as ctx:
            jd_extractor.extract_jd_from_html(captcha_html, source_url="https://example.com/jobs/1")
        self.assertIn("CAPTCHA", str(ctx.exception))

        # SSRF guardrails reject private/loopback/non-http URLs
        for bad_url in (
            "file:///etc/passwd",
            "http://localhost:8080/admin",
            "http://127.0.0.1:8000/api",
            "http://169.254.169.254/latest/meta-data/",
            "http://10.0.0.5/internal",
        ):
            with self.assertRaises(jd_extractor.JdExtractionError):
                jd_extractor.validate_public_url(bad_url)

    def test_cli_jd_command_submit_jd_url_and_wizard_url_extraction(self) -> None:
        colors = resume_cli.Theme(enabled=False)
        sample_extracted = jd_extractor.ExtractedJobDescription(
            source_url="https://www.linkedin.com/jobs/view/4123456789/",
            canonical_url="https://www.linkedin.com/jobs/view/4123456789/",
            title="Staff Backend Engineer",
            company="Acme Tech",
            location="Remote",
            employment_type="FULL_TIME",
            description="Responsibilities\n- Build high-throughput Java 27 & Spring Boot systems.\n- Lead architecture.",
            extraction_method="JSON-LD (schema.org/JobPosting)",
        )

        with tempfile.TemporaryDirectory() as tmp:
            cfg_path = Path(tmp) / "cli-config.json"
            export_path = Path(tmp) / "env.sh"
            client = resume_cli.BrunoApiClient("http://localhost:8080", user_id="user-dharam-01")
            config = {
                "username": "user-dharam-01",
                "url": "http://localhost:8080",
                "profile": "",
                "jobDescription": "",
            }

            # 1. `jd <url>` extracts, saves config, auto-fills empty profile, and exports env vars
            buf = io.StringIO()
            with (
                patch.object(resume_cli, "extract_jd_from_url", return_value=sample_extracted),
                redirect_stdout(buf),
            ):
                resume_cli.execute_command(
                    ["jd", "https://www.linkedin.com/jobs/view/4123456789/"],
                    client,
                    config,
                    cfg_path,
                    colors,
                    export_env_path=str(export_path),
                )
            self.assertEqual(config["profile"], "Staff Backend Engineer")
            self.assertIn("Acme Tech", config["jobDescription"])
            self.assertEqual(config["jdSourceUrl"], "https://www.linkedin.com/jobs/view/4123456789/")
            env_text = export_path.read_text(encoding="utf-8")
            self.assertIn("export RESUME_CLI_JD=", env_text)
            self.assertIn("export RESUME_CLI_JD_URL=", env_text)
            self.assertIn("EXTRACTED JOB DESCRIPTION", buf.getvalue())

            # 2. `submit --resume ... --jd-url <url>` extracts JD on the fly and passes it to Bruno client
            upload_resp = {"resumeId": "RES-00000012", "state": "PENDING", "status": "UPLOADED"}
            with (
                patch.object(resume_cli, "extract_jd_from_url", return_value=sample_extracted),
                patch.object(client, "submit_resume", return_value=upload_resp) as mock_submit,
                redirect_stdout(io.StringIO()),
            ):
                resume_cli.execute_command(
                    [
                        "submit",
                        "--resume/tmp/my.pdf",
                        "--jd-urlhttps://www.linkedin.com/jobs/view/4123456789/",
                    ],
                    client,
                    {"username": "user-dharam-01", "url": "http://localhost:8080", "profile": "", "jobDescription": ""},
                    cfg_path,
                    colors,
                )
            mock_submit.assert_called_once()
            call_kwargs = mock_submit.call_args.kwargs
            self.assertEqual(call_kwargs["target_role"], "Staff Backend Engineer")
            self.assertIn("Build high-throughput Java 27", call_kwargs["job_description"])

            # 3. Interactive wizard: pasting a URL at `add JD :: ` extracts JD and auto-fills empty profile
            with (
                patch("builtins.input", side_effect=["user-url-01", "", "https://www.linkedin.com/jobs/view/4123456789/"]),
                patch.object(resume_cli, "extract_jd_from_url", return_value=sample_extracted),
                redirect_stdout(io.StringIO()),
            ):
                wizard_cfg = resume_cli.prompt_config_wizard(
                    {}, "http://localhost:8080", cfg_path, colors
                )
            self.assertEqual(wizard_cfg["profile"], "Staff Backend Engineer")
            self.assertEqual(wizard_cfg["jdSourceUrl"], "https://www.linkedin.com/jobs/view/4123456789/")
            self.assertIn("Build high-throughput Java 27", wizard_cfg["jobDescription"])

    def test_bruno_env_var_sanitization_flattens_multiline_jd(self) -> None:
        multiline_jd = "Role: Staff Software Engineer | Company: Walmart\n\nPosition Summary...\r\n- Java 27\n- Kafka"
        sanitized = resume_cli.BrunoApiClient._sanitize_env_var(multiline_jd)
        self.assertNotIn("\n", sanitized)
        self.assertNotIn("\r", sanitized)
        self.assertIn("Role: Staff Software Engineer | Company: Walmart Position Summary...", sanitized)
        # Must match Bruno CLI's exact /^([^=]+)=(.*)$/ validator (without dotAll)
        self.assertIsNotNone(resume_cli.re.match(r"^([^=]+)=(.*)$", f"jobDescription={sanitized}"))


if __name__ == "__main__":
    unittest.main()
