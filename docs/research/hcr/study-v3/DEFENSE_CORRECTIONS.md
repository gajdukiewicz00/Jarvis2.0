# Proposed defense wording based on observed results

The original BA DOCX and defense PPTX were not edited. These are proposed replacements for a future results presentation; they must not be mistaken for approved supervisor edits. Keep the title and the three-mode scope. “Fusion” and “Hybrid” denote the same RRF mode.

| Location | Proposed wording |
|---|---|
| Slide 3 speech, planned tasks | “I audited the existing Jarvis retrieval components, implemented the specified classification workflow and evaluated three modes on a frozen synthetic collection.” |
| Slide 4, retrieval design | “Each memory and question has three validated descriptions of at most eight words. Semantic takes the best content-chunk similarity; Classification takes the best of nine description-pair similarities. Fusion combines up to twenty unique sources per branch with equal-weight RRF, constant sixty, and returns at most five original records.” |
| Slide 6, replace “Planned study” | “Executed synthetic study: 300 records, 100 questions, 50 scenarios; separate 30-record/20-question pilot. Human annotation review pending.” |
| Slide 6, replace a target-only quality claim | “Recall@5: Semantic 0.845; Classification 0.410; Fusion 0.625. Fusion minus Semantic: −0.220; 95% scenario-bootstrap interval [−0.300, −0.143]. The +0.10 improvement target was not reached.” |
| Slide 6 speaker notes, statistics | “The two-sided scenario-level randomization test used 100,000 sign flips, p≈0.000010 with a plus-one estimator. The interval used 10,000 resamples of whole scenarios. These results indicate a disadvantage for Fusion on this labelled collection, not an improvement. Replays are not independent samples.” |
| Slide 6 speaker notes, multi-source target | “Fusion retrieved every required source for 2 of 15 multi-memory questions; the target of 10 was not met.” |
| Slide 7, implementation | “The CLI supports import, indexing, three-mode retrieval, source inspection, frozen comparison, statistical analysis, replay and JSON/CSV export. Missing indexes or hash mismatches block comparison. Requested-mode failures remain visible.” |
| Slide 8, isolation/deletion | “Twenty cross-namespace negative checks passed. Active database representations and application caches were deleted transactionally; snapshots were invalidated. Historical exports and backups are separate retained copies.” |
| Slide 8, performance | Use the three actual fresh-query p95 values from `VERIFICATION.md`. State 100 questions × three repeats per mode, warm model weights, query/result/text-embedding caches disabled, 30-second timeout, local hardware and concurrency one. Do not reuse the excluded partial timing run. |
| Slide 9, conclusion | “The contribution is a working method and reproducible evaluation, including a negative result. Generic descriptions can lose scenario-specific information. Further validation requires independent human label review and broader datasets; no quality improvement is claimed for this experiment.” |

Keep the distinction between an implemented mechanism, an executed check, an unmet target and an unverified claim. Do not say that all Jarvis subsystems pass, that human reviewers approved the labels, that a new UI was built, that full WCAG compliance was established, or that deleting active rows erases Git history/backups. The agent walkthrough is not a user study.
