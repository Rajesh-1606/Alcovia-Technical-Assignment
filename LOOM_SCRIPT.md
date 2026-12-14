# Loom script (target ~13 min)

Speak naturally. Bullets are talking points, not lines to read. Before recording: `mvn spring-boot:run`, open http://localhost:8080/admin in one tab, keep the Outbox page in a second tab, keep a terminal ready with the curl command.

---

## PART 1: DEMO (about 6 min)

**0:00 Intro (20s)**
- "This is the Alcovia engine: it takes a student from paid to actively using the app with no manual chasing, and the admin panel is the one place to watch and step in."
- "Payments, WhatsApp, SMS and email are mocked. The Outbox page shows exactly what would have been sent."

**0:20 Stage 1: trigger and idempotency (1 min)**
- Run the payment webhook curl. Show the student appearing in the pipeline at the parent-onboarding stage.
- Run the **same curl again**. Point at `duplicate:true`. Outbox has no new messages.
- Mention: "Grant a trial from the admin panel goes through the same method, so both paths behave identically."

**1:20 Stage 2: link and CRO notification (45s)**
- Open Outbox & history for the student: WhatsApp and email to the parent, plus the CRO notification.
- Say: "The link is a 192-bit random token that expires, and maps to exactly one student."

**2:05 Stage 3: reminders and quiet hours (1.5 min). THE KEY MOMENT**
- Use the time machine: **Jump to 10 PM IST**.
- Show: the reminder is due but not sent; the pipeline shows it scheduled for 8 AM.
- **Jump to 8 AM IST**. Reminders go out to parent and CRO. Show them in the Outbox.
- Say: "It is held, not skipped and not sent at night. IST is enforced regardless of the server's timezone."

**3:35 Stage 4: form submit to app link (1 min)**
- Open the parent form link. Submit with a bad student phone (`abc`) to show validation, then a valid one.
- Outbox: the APK link goes immediately to the parent and student phone.
- Say: "The submit is a server-side event, so there is no polling."

**4:35 Stage 5: first login and adaptive questions (1 min)**
- Open Student app. Say: "First launch is my installed plus first-login signal."
- Answer **No** to exam prep. Show that no exam question appears.
- Briefly show the question tree in Configuration and say it is editable without a deploy.

**5:35 Finish (25s)**
- Student reaches active. Show the pipeline stage and time-in-stage match.

**6:00 Failures and admin panel (quick, 1 min, can overlap above)**
- Create a student with phone ending `111` (fails once, retries) and `000` (invalid number).
- Show the **Needs attention** list with Retry and Dismiss.
- Quickly show: pause/resume, manual resend, config page (interval, quiet hours, max reminders, templates).

---

## PART 2: REASONING (about 7 min)

**Architecture (1.5 min)**
- Spring Boot monolith with one database. Chosen deliberately: at 10x students a single service and Postgres is enough, and it is far simpler to reason about than queues and microservices.
- Core idea: a **transactional outbox**. A state change and the messages it causes are committed in one transaction. A worker then delivers them.
- A scheduled-jobs table drives reminders and monitoring, so timing lives in the database, not in memory.

**No duplicates (1 min)**
- Trigger: payment id (or trial phone + student name) is a unique column. Concurrent duplicates are settled by the constraint. I tested with 8 parallel calls.
- Messages: each has a unique key, so the same message cannot be inserted twice.
- Honest caveat: delivery is at-least-once. A real provider would also get the key as its idempotency key.

**No silent failures (1 min)**
- Transient error: retry with backoff.
- Permanent error: fail over to another channel (WhatsApp to SMS).
- Everything failed: the message becomes `UNDELIVERED` and appears in Needs attention. Bounced emails and invalid numbers surface there too.

**Restart safety (45s)**
- Everything pending is in the database. Workers claim rows with `FOR UPDATE SKIP LOCKED`, so after a restart they pick up where they stopped, and two workers never take the same row.

**Quiet hours and time (45s)**
- IST computed explicitly, not from the server timezone. Enforced when scheduling and again when sending, as a safety net.
- All time goes through a ClockService, which is why the time machine works.

**Escalation decision (45s)**
- Six reminders at 4h is about 2 active days, since quiet hours leave 3 per day. That matches the 48h link life. Further reminders become nagging, so the CRO is asked to call and automation stops. The student keeps their real stage with an ESCALATED flag. Resend restarts the cycle. All configurable.

**Question decision model and LLM use (1 min)**
- Rule-based branching tree, stored as editable data, validated on save.
- Reason: the requirement is a hard guarantee that nothing contradicts an earlier answer. Rules give that, are auditable, and ops can edit them.
- Where I would use an LLM later: suggesting branching rules to admins, summarising answers into a CRO brief, and drafting message wording. Never in the live "what to show next" path.

**Install detection (20s)**
- A download click or install cannot prove use. First app launch/login is the signal; the tracked APK link is only a secondary signal.

**What I left out of v1 (45s)**
- Real gateways, admin login (put behind SSO/VPN), pagination, per-parent quiet hours, migrations (uses `ddl-auto`), multi-timezone, Postgres path untested.
- Trial identity (phone + name) would collapse twins with identical names.
- Stage 6 exists as a working slice: study-log nudges to student, then parent, then CRO; missed mentor session alerts; inactivity escalation.

**Metrics (45s)**
- Payment-to-form and form-to-first-login conversion and time.
- % delivered on first channel, undelivered rate.
- Reminders needed per completion, escalation rate.
- Question completion rate, Day-7 study-log rate.
- "If escalation rate rises or first-channel delivery drops, something is wrong."

**What breaks first at 10,000 students (30s, optional, they ask this later)**
- The single outbox poller and the admin pipeline page without pagination. Fix: partition workers by student id, add pagination and indexes.

---

## Tips
- Rehearse the 10 PM to 8 AM sequence twice; it is the most important part.
- Say "I assumed X" out loud whenever you hit an assumption. They grade how you handle ambiguity.
- Be ready to explain any line of code, especially `OutboxWorker`, `QuietHoursService` and `OnboardingService`.
