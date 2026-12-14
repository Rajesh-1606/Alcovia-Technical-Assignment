# Loom: click-by-click demo and talk track

Total target: 12-14 min. Part A is the demo (about 7 min). Part B is the reasoning (about 6 min).
"SAY" = what to say out loud (paraphrase it). "DO" = what to click or type.

---

## 0. Before you hit Record (not on video)

1. Terminal: `cd alcovia-engine` then `mvn spring-boot:run`. Wait for "Started AlcoviaEngineApplication".
2. If the old `data/` folder has old students and you want a clean demo, stop the app, delete the `data` folder, start again.
3. Open Chrome with **3 tabs**:
   - Tab 1: http://localhost:8080/admin (Pipeline)
   - Tab 2: http://localhost:8080/admin/notifications (Outbox & history)
   - Tab 3: http://localhost:8080/admin/config (Configuration)
4. Make sure the clock is at real time: on the Pipeline tab click **Reset clock**.
5. Have the README open in your editor, and the terminal with the curl command ready (below).
6. Zoom the browser to about 110% so the viewer can read it.

Curl for the payment webhook (PowerShell: use `curl.exe`, not `curl`):

```
curl.exe -X POST http://localhost:8080/api/webhooks/payment -H "Content-Type: application/json" -d "{\"paymentId\":\"pay_demo_1\",\"studentName\":\"Aarav Sharma\",\"parentName\":\"Rajesh Sharma\",\"parentPhone\":\"9876543210\",\"parentEmail\":\"rajesh@example.com\"}"
```

---

# PART A: DEMO

## A1. Intro (0:00 - 0:30)

**SAY:** "Hi, I'm <name>. This is my zero-touch onboarding engine for Alcovia. A student enters when a payment succeeds or an admin grants a trial, and the system takes them to 'active in the app' without anyone chasing by hand. The admin panel is the single place to watch, configure and step in. Payments, WhatsApp, SMS and email are mocked, and the Outbox page shows exactly what would have been sent. I'll demo one student end to end, then explain the design."

**DO:** Show Tab 1 (Pipeline). Point at the Time machine card, the stage counters, Needs attention, Grant trial, and the pipeline table. Keep it to 15 seconds.

## A2. Stage 1: trigger and idempotency (0:30 - 2:00)

**DO (path 1, payment webhook):**
1. Switch to the terminal and run the curl command above.
2. Show the JSON response (a created student id, `duplicate:false`).
3. Switch to Tab 1 and refresh. Aarav Sharma appears with stage **Waiting for parent form**, trigger source payment, CRO CRO-Priya (the default).

**SAY:** "This is the Razorpay-style webhook. The payment id is a unique key in the database."

**DO (prove idempotency):**
4. Run the **exact same curl again**.
5. Show the response now says `duplicate:true`.
6. Refresh the pipeline: still one Aarav. Open Tab 2 (Outbox): no new messages were added.

**SAY:** "Same payment event twice, one student, no duplicate messages. This is enforced by a unique constraint, not an in-memory check, so it also holds across restarts and parallel retries. I tested it with 8 parallel calls."

**DO (path 2, admin trial):**
7. On Tab 1, in the **Stage 1 · Grant a trial** card, fill in:
   - Student name: `Meera Iyer`
   - Parent name: `Sunil Iyer`
   - Parent phone: `9123456780`
   - Parent email: `sunil@example.com`
   - Assigned CRO: leave `CRO-Priya`
8. Click **Start onboarding**. A green message confirms it.
9. Click **Start onboarding** again with the same details (re-fill if the form cleared). It says it already exists.

**SAY:** "Admin trial and payment go through the same method, so they behave identically. A double click can't start onboarding twice." (You will continue the demo with **Aarav**; Meera is just proof of the trial path. Optional: skip steps 7-9 if short on time.)

## A3. Stage 2: parent link and CRO notification (2:00 - 3:00)

**DO:**
1. In the pipeline, click **Aarav Sharma** (opens his Details page).
2. Scroll to **Notification history**. Point at the rows:
   - To **PARENT** on **WHATSAPP**: the message with the onboarding link
   - To **PARENT** on **EMAIL**: the same link
   - To **CRO**: "new student entered onboarding"
3. Point at the status (SENT), tries, and timestamps in IST.
4. Point at **Links** card: Open parent form, Tracked APK link, Open student app.
5. Point at **Pending automation**: a REMINDER job at a time about 4 hours away.

**SAY:** "Within seconds the parent got a WhatsApp and an email with a unique link, and the CRO was told. The link is a 192-bit random token, it expires, and it maps to exactly one student, so it can't expose anyone else's data. Pending automation shows the next reminder is already scheduled in the database. That is why a restart can't lose it."

## A4. Stage 3: reminders and QUIET HOURS (3:00 - 5:00) **MOST IMPORTANT**

**SAY first:** "Reminders go to the parent and the CRO every 4 hours if the form isn't done. Notifications are only allowed between 8 AM and 8 PM IST. I'll use the time machine to fast-forward."

**DO:**
1. Go to Tab 1 (Pipeline). Click **Jump to 10 PM IST**.
2. Point at the clock pill (top right) and the Time machine card: it shows engine time of about 22:00 IST and a badge saying **quiet right now**.
3. Click **Run due jobs now**.
4. Look at Aarav's row: **Next automated action** now shows a time of **8:00 AM** the next day, and Reminders is still `0`.
5. Open Tab 2 (Outbox): there is **no** reminder sent at night.

**SAY:** "The reminder was due, but it's 10 PM, so it was not sent and not skipped. It was rescheduled for 8 AM. IST is computed explicitly, so this works whatever timezone the server runs in. I also enforce it a second time at the moment of sending, as a safety net."

**DO:**
6. Back on Tab 1, click **Jump to 8 AM IST**, then **Run due jobs now**.
7. Open Tab 2 (Outbox): reminder messages now appear to the **PARENT** (WhatsApp and email) and to the **CRO**. Reminder count in the pipeline goes to `1`.
8. (Optional, 20s) Click **+4 hours** then **Run due jobs now** and show reminder 2. Say: "Every 4 hours, inside the window."

**SAY:** "Interval, quiet hours and max reminders are all in the Configuration page, not hard-coded. After 6 reminders the CRO gets an escalation and automation stops. I'll explain why 6 later."

## A5. Stage 4: parent submits form, app link sent (5:00 - 6:00)

**DO:**
1. On Aarav's row, click **Parent form** (opens in a new tab).
2. First show validation: type `abc` into **Student's mobile number**, click **Submit & get the app link**. An error appears.
3. Enter `9876543211` and submit.
4. The page says "Thank you! The form is complete."
5. Go to Aarav's Details page (or Tab 2 Outbox) and refresh: the stage is now **Waiting for app install / first login**, and new messages show: the **APK link** to the parent's phone, the parent's email, and the **student's phone**.
6. Pending automation now has reminders again (same rules, until first login).

**SAY:** "The submit is a server-side request, so the system knows instantly. No polling, no human. The APK link goes right away to both phones. Because it's a response to a user action, it ignores quiet hours. Reminders continue under the same rules until the student has actually opened the app."
**ALSO SAY (install detection):** "How do I know it's installed? A download click doesn't prove that. I treat the **first app launch and login** as the signal, and I store the APK link click only as a secondary signal."

## A6. Stage 5: install, first login, adaptive questions (6:00 - 7:30)

**DO:**
1. On the Details page click **Tracked APK link**. It shows "Download Alcovia, your download was recorded". On Aarav's page, "APK link clicked" now has a timestamp but **First login** is still empty.
2. Click **Open the app**, then **Log in** if shown. First login is recorded, and the stage becomes **In-app onboarding questions**.
3. Questions appear one by one:
   - "Are you currently preparing for a competitive exam (JEE / NEET / SAT)?" Click **No**.
   - Continue answering the next questions (business questions, study hours). Point out: **no exam question ever appears** (not "which exam", not "hours on exam prep").
4. After the last question the app home shows "Onboarding complete. You're active on Alcovia".
5. Back in admin, Aarav's stage is **Active**, with the answers listed under "In-app onboarding answers".

**SAY:** "The next question is chosen by rules. Each question can have a showIf condition on an earlier answer. Because the visible set is recomputed from the stored answers each time, a student who said No to exam prep can never see exam content. It's a hard guarantee."

**DO (admin edit, 30s):**
6. Go to Tab 3 (Configuration). Scroll to the onboarding question tree (JSON). Show `q_exam_name` with `showIf q_exam equals Yes`.
7. Say: "Ops can edit this and save without a deploy. It's validated on save, so a bad tree can't be saved." (You don't need to change it. Optionally change a question's text and save to show the success message.)

## A7. Failures and Needs attention (7:30 - 8:30)

**DO:**
1. Tab 1: Grant a trial for `Kabir Rao`, parent `Anil Rao`, phone `9000000000` (ends in 000 = invalid number), email `anil@example.com`. Click **Start onboarding**.
2. Grant another: `Diya Nair`, parent `Latha Nair`, phone `9000000111` (fails once, then retries), email `latha@bounce.com` (email containing "bounce" simulates a bounce).
3. Click **Run due jobs now** a couple of times (or +30 min).
4. Look at **Needs attention**: items show invalid number / bounced email / undelivered, each with **Retry** and **Dismiss**.
5. Open Kabir's details: **Parent contact** card lets you fix the phone and Save. Then click **Retry** on the failed message.
6. In Diya's history show a message that failed once, was retried (Tries = 2), and a **fallback** badge where WhatsApp failed over to SMS.

**SAY:** "Nothing fails silently. Transient errors are retried with backoff. Permanent errors fail over to another channel. If everything fails the message is marked UNDELIVERED and lands in Needs attention, where an ops person can fix the number and retry without asking an engineer."

## A8. Admin controls and Stage 6 (8:30 - 9:30)

**DO:**
1. On the pipeline: click **Pause** on a student. A **PAUSED** badge appears and their reminders stop. Click **Resume**.
2. Click **Resend** on a student: say "manual override, re-sends the current step now, even in quiet hours or when paused. It's not the normal path."
3. Show the **In stage** column and the **STUCK** badge: "This is time in stage, derived from when the stage was entered, so it always matches reality."
4. Stage 6: open Aarav (Active). In "Stage 6 · simulate an event" type `Mentor 1:1, 5 PM`, click **Missed mentor session**. In history, student, parent and CRO were notified.
5. Study log nudge: on Tab 1 click **Jump to 6 PM IST**, **Run due jobs now**: student nudge (no log today). Click **+1 day**, run again: parent nudge after 2 missed days; once more: CRO escalation after 3. (Show this briefly or just explain it.)
6. Tab 3 Configuration: show reminder interval, quiet hours, max reminders, link validity, stuck threshold, retry settings, message templates.

---

# PART B: REASONING (talk over the README or a simple diagram)

Aim for about 6 minutes. Suggested order, with approximate timing.

**B1. Architecture (1:15)**
- "One Spring Boot app and one database (H2 for the demo, PostgreSQL-ready). I chose a simple monolith on purpose: at 10x students a single service plus Postgres is plenty, and it's much easier to make correct than queues and microservices."
- "Three ideas: a **state machine** for the student stage, a **jobs table** for anything that happens later (reminders, daily checks), and a **transactional outbox** for every message."
- "When something happens, e.g. the parent submits, I change the stage, create the outbox rows and schedule the next job **in one transaction**. A worker then delivers the outbox rows."

**B2. Duplicates (1:00)**
- "Triggers: the payment id (or trial phone + student name) is a unique column. A duplicate webhook or a double click hits the constraint and returns `duplicate:true`."
- "Messages: every message has a unique key, so the same logical message can't be queued twice."
- "Honest caveat: delivery is at-least-once. If the server dies after the provider accepted but before I recorded it, a retry could resend. A real provider would also receive my key as its idempotency key."

**B3. No silent failures (1:00)**
- "Transient failure: retry with backoff, configurable. Permanent failure: fail over WhatsApp to SMS. Total failure: UNDELIVERED, visible in Needs attention, plus bounced emails and invalid numbers."
- "Every attempt is logged per student: channel, status, tries, error, timestamps."

**B4. Restart safety (0:45)**
- "All state is in the database: pending jobs and queued messages. After a restart the workers just continue. Rows are claimed with `FOR UPDATE SKIP LOCKED`, so even with two instances nobody sends the same row twice."

**B5. Time and quiet hours (0:45)**
- "All 'now' comes from one ClockService, which is also how the time machine works. Quiet hours are computed in Asia/Kolkata explicitly. I enforce them when scheduling and again at send time."
- "A held message moves to 8 AM, it is never dropped."

**B6. Escalation decision (0:45)**
- "6 reminders at 4 hours. Quiet hours leave 3 per day, so that's about 2 days, matching the 48-hour link life. More than that is nagging and annoys the parent, so after 6 the CRO gets an escalation to call, and automation stops. The student keeps their real stage with an ESCALATED flag. 'Resend' restarts the cycle. All of it is configurable."

**B7. Decision model and LLM use (1:00)**
- "It's a rule-based tree stored as data: each question has options and an optional showIf on an earlier answer. Ops edit it in the admin panel; it's validated on save."
- "Why not an LLM here: the requirement is that the student must never see something contradicting their answers. Rules give a hard, testable guarantee and are auditable. An LLM could drift."
- "Where I would use an LLM: suggest new branching rules to admins from answer data, summarise a student's answers into a CRO briefing, and draft or localise message wording. Always with a human or a rule in front, never in the live path."

**B8. What I left out of v1 (0:45)**
- Real Razorpay/WhatsApp/SMS providers (mocked), admin login (would put behind SSO), pagination, per-parent quiet hours, database migrations (uses `ddl-auto`), multiple timezones, Postgres path untested, twins with the same name on one phone collapse in trial identity. Stage 6 is a working slice.

**B9. Metrics (0:45)**
- Payment-to-form and form-to-first-login conversion and time.
- % of messages delivered on the first channel; undelivered rate.
- Reminders needed per completion; escalation rate.
- Question completion rate; Day-7 study-log rate.
- "If first-channel delivery drops or escalation rate rises, something is broken."

**B10. 10,000 students (0:20, optional)**
- "First to break: the single outbox poller and the un-paginated pipeline page. Fix: partition workers by student id, paginate, add indexes."

**Close (0:15):** "Thanks. README has run steps and assumptions. Happy to go deeper in the interview."

---

## Cheat sheet of demo values

| Purpose | Value |
|---|---|
| Normal parent phone | `9876543210` |
| Student phone | `9876543211` |
| Invalid number | phone ends `000` |
| Fails once then retries | phone ends `111` |
| Always times out | phone ends `222` |
| Email bounce | email contains `bounce` |
| Bad student phone test | `abc` |

## Recording tips
- Rehearse A4 (10 PM to 8 AM) twice. It is the part they will watch most closely.
- If a click doesn't do what you expect, say so and move on. Honesty is graded.
- If something looks different from this script (labels, order), follow what the screen shows; I wrote this from the templates and README and haven't run the app.
