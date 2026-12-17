package com.techendear.app.support;

import com.techendear.app.agent.model.DeveloperAgentOutput;
import com.techendear.app.agent.model.HiringManagerAgentOutput;
import com.techendear.app.agent.model.HrAgentOutput;
import com.techendear.app.core.ai.ChatClientPort;
import com.techendear.app.resume.constant.OptimizationPriority;
import com.techendear.app.resume.model.response.AiSlopAnalysis;
import com.techendear.app.resume.model.response.OptimizationArea;
import com.techendear.app.resume.model.response.ScoredCriterion;
import com.techendear.app.resume.model.response.SixSecondScanEvaluation;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration
public class HermeticAiTestConfig {

    @Bean("extractionChatClient")
    @Primary
    public ChatClientPort hermeticExtractionChatClient() {
        return new ChatClientPort() {
            @Override
            public <T> T generateStructured(
                    String systemPrompt, String userPrompt, Class<T> responseType) {
                DeveloperAgentOutput output =
                        new DeveloperAgentOutput(
                                "Jane Doe",
                                "Senior Backend Engineer",
                                7,
                                List.of("Java", "Spring Boot", "Kafka", "Redis", "MongoDB", "AWS"),
                                List.of(
                                        "Reduced p99 checkout latency from 850ms to 140ms for 3M daily requests",
                                        "Led migration of 12 services to Spring Boot on Kubernetes, cutting deploy time by 70%"),
                                List.of("B.Tech Computer Science - State University (2018)"),
                                "Add GitHub profile link alongside LinkedIn to streamline technical verification.");
                return responseType.cast(output);
            }

            @Override
            public String providerName() {
                return "stub-ollama:gemma3:270m";
            }
        };
    }

    @Bean("analysisChatClient")
    @Primary
    public ChatClientPort hermeticAnalysisChatClient() {
        return new ChatClientPort() {
            @Override
            public <T> T generateStructured(
                    String systemPrompt, String userPrompt, Class<T> responseType) {
                if (responseType == HrAgentOutput.class) {
                    HrAgentOutput hr =
                            new HrAgentOutput(
                                    new ScoredCriterion(
                                            "ATS Compatibility",
                                            86,
                                            "Strong keyword overlap and clean single-column headings.",
                                            "Include exact job description phrases like 'distributed tracing' in Skills."),
                                    new AiSlopAnalysis(
                                            18,
                                            List.of("fast-paced environment"),
                                            "Mostly concrete metrics with one generic filler bullet.",
                                            "Replace 'Responsible for various projects in a fast-paced environment' with a concrete delivery metric."),
                                    new SixSecondScanEvaluation(
                                            84,
                                            "Clear senior backend trajectory with immediate latency and scale metrics.",
                                            List.of(
                                                    "7 years Java/Spring Boot",
                                                    "3M daily requests latency win"),
                                            List.of("One vague filler bullet in current role"),
                                            "Move the Kafka 40k events/sec metric into the top summary line."),
                                    new ScoredCriterion(
                                            "Resume Structure",
                                            88,
                                            "Logical reverse-chronological section ordering.",
                                            "Group Skills into Languages, Frameworks, Data Stores, and Cloud for faster scanning."),
                                    new ScoredCriterion(
                                            "Text Structure",
                                            82,
                                            "Crisp action verbs on 2 of 3 bullets; one weak passive bullet.",
                                            "Start every bullet with an active outcome verb and keep each under 22 words."),
                                    List.of(
                                            new OptimizationArea(
                                                    OptimizationPriority.P1_HIGH,
                                                    "AI Slop Reduction",
                                                    "Generic filler bullet dilutes senior impact.",
                                                    "Responsible for various projects in a fast-paced environment",
                                                    "Owned payment webhook retry service handling 500k webhooks/day with 99.98% delivery SLA",
                                                    6,
                                                    "Replace vague duties with owned systems and measured SLAs.")));
                    return responseType.cast(hr);
                }

                HiringManagerAgentOutput hm =
                        new HiringManagerAgentOutput(
                                new SixSecondScanEvaluation(
                                        85,
                                        "Immediate proof of production scale and microservice ownership.",
                                        List.of(
                                                "p99 latency optimization",
                                                "12-service Kubernetes migration"),
                                        List.of("Missing failure-mode or on-call ownership scope"),
                                        "Highlight team size mentored and architecture design docs authored."),
                                new ScoredCriterion(
                                        "Impact & Metric Quantification (XYZ)",
                                        84,
                                        "Strong XYZ metrics on top bullets; one unquantified bullet.",
                                        "Quantify business revenue or error-rate drop alongside the 70% deploy speedup."),
                                new ScoredCriterion(
                                        "Technical Depth & Credibility",
                                        87,
                                        "Specific Redis caching and Kubernetes migration details signal authentic ownership.",
                                        "Briefly state cache invalidation strategy to deepen architectural credibility."),
                                new ScoredCriterion(
                                        "Skill-to-Experience Traceability",
                                        79,
                                        "PostgreSQL and Terraform are listed in Skills without experience bullets.",
                                        "Tie PostgreSQL and Terraform to concrete bullets or trim unused skills."),
                                List.of(
                                        new OptimizationArea(
                                                OptimizationPriority.P2_MEDIUM,
                                                "Skill Traceability",
                                                "Listed skills PostgreSQL and Terraform lack evidence in Experience.",
                                                "Skills: Java, Spring Boot, Kafka, Redis, MongoDB, PostgreSQL, Docker, Kubernetes, AWS",
                                                "Provisioned AWS EKS and RDS PostgreSQL via Terraform modules across 3 regions",
                                                5,
                                                "Add one bullet demonstrating Terraform and PostgreSQL usage in production.")));
                return responseType.cast(hm);
            }

            @Override
            public String providerName() {
                return "stub-google-genai:gemini-3.5-flash-lite";
            }
        };
    }
}
