# Alcovia Zero-Touch Student Onboarding & Engagement Engine

Takes a student from **paid / trial** to **active in the app**, then keeps them engaged, with no manual chasing. The admin panel is the single place to watch, configure and step in.

**Stack:** Java 21, Spring Boot 3.4, Thymeleaf, JPA. H2 file database by default (PostgreSQL mode, so data survives restarts); PostgreSQL optional via `docker-compose.yml`. Payments, WhatsApp, SMS and email are **mocked**; the *Outbox & history* page shows exactly what would have been sent.

## Run
```
mvn spring-boot:run        # then open http://localhost:8080/admin
mvn test                   # 15 tests, including the full payment -> active flow
```
Requires Java 21+ and Maven. To use Postgres: `docker compose up -d`, then set `SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/alcovia`, `SPRING_DATASOURCE_USERNAME=alcovia`, `SPRING_DATASOURCE_PASSWORD=password` (the Postgres path is not covered by the tests).
If you change the H2 username/password after the first run, delete the `data/` folder once. A `Dockerfile` is included for optional hosting; set `APP_BASE_URL` to the public URL.

## What is built
| Stage | Behaviour |
|---|---|
| 1 Trigger | `POST /api/webhooks/payment` (simple JSON or a Razorpay `payment.captured` event, optional HMAC signature) **or** admin "Grant a trial". Both go through one method. |
| 2 Parent link | Unique expiring link sent by WhatsApp (SMS fallback) **and** email; CRO notified. |
| 3 Reminders | Every 4h to parent + CRO, only 8 AM-8 PM IST (a 10 PM reminder goes out at 8 AM). After 6 reminders the CRO gets an escalation and automation stops. |
| 4 App link | Form submit triggers the APK link immediately to parent and student phone. Same reminder rules until first login. |
| 5 Adaptive questions | Rule-based branching tree, editable in the admin panel (validated on save). Unfinished questions trigger the same reminder rules. |
| 6 Monitoring | Daily study-log check (student, then parent after 2 missed days, then CRO after 3), missed mentor session alerts, inactivity escalation. |
| Admin | Pipeline with time-in-stage, Needs-attention list, per-student history, grant trial, pause/resume, manual resend, retry failed sends, fix contact details, full configuration, time machine. |

## Try it (about 5 minutes)
1. **Trigger:** use "Grant a trial" on the dashboard, or
   `curl -X POST localhost:8080/api/webhooks/payment -H "Content-Type: application/json" -d '{"paymentId":"pay_1","studentName":"Aarav","parentName":"Rajesh","parentPhone":"9876543210","parentEmail":"r@example.com"}'`.
   Repeat it: the response says `duplicate:true` and nothing is re-sent.
2. **Quiet hours:** click **Jump to 10 PM IST**. The reminder is due but not sent; the pipeline shows it scheduled for 8 AM. Click **Jump to 8 AM IST** and the reminders go out (see *Outbox & history*).
3. **Parent form:** open "Parent form" from the pipeline and submit (try `abc` as the student phone to see the error). The APK link is sent at once.
4. **Install detection:** open "Student app". The first launch is the "installed + first login" signal.
5. **Questions:** answer "No" to exam prep; no exam question ever appears. Edit the tree under *Configuration*.
6. **Stage 6:** on a student's page use *Missed mentor session*; jump to 6 PM IST on consecutive days without logging to see student, parent, then CRO nudges.
7. **Failures** (demo numbers): phone ending `000` = invalid number, `111` = fails once then retries, `222` = always times out, email containing `bounce` = bounce. They appear under *Needs attention* with Retry / Dismiss.

## Key decisions
- **Transactional outbox.** A state change and the messages it causes are committed together; a worker delivers them (rows claimed with `FOR UPDATE SKIP LOCKED`). A restart loses nothing, and a unique key per message prevents duplicates. Transient errors retry with backoff, permanent ones fail over (WhatsApp to SMS), and if everything fails the message becomes `UNDELIVERED` in *Needs attention*. Delivery is at-least-once; a real provider would also receive the key as its idempotency key.
- **Idempotent trigger.** Payment id (`PAY:<id>`) or `TRIAL:<phone>:<student name>` is a unique column; concurrent duplicates are settled by the constraint (tested with 8 parallel calls).
- **Quiet hours** are IST regardless of server timezone, enforced both when scheduling and when sending. Held messages move to 8 AM, never dropped. Direct responses to a user action (first link, APK link) and admin overrides ignore quiet hours.
- **Escalation:** 6 reminders at 4h is about 2 active days (3 per 12-hour window), matching the 48h link life. Then the CRO is asked to call and automation stops; the student keeps their real stage with an ESCALATED flag. *Resend* restarts the cycle.
- **Install detection:** the first app launch/login. A download click or install alone can't prove the student actually opened the app; the tracked APK link is stored only as a secondary signal.
- **Secure links:** 192-bit random tokens, parent token expires (configurable), each token maps to exactly one student. Student pages use a separate token, never an id.
- **Stage correctness:** the stage changes in one place, inside the same transaction as its side effects; "stuck" is derived from the time the stage was entered.
- **LLM use:** none in the question path. Branching is deterministic rules, giving a hard guarantee that nothing contradicts an earlier answer, plus it is auditable and editable by ops. An LLM could later *suggest* branching rules to admins or summarise answers for CROs.

## Assumptions and v1 cuts
- Gateways are mocked; no admin login (put it behind SSO/VPN); no pagination; one global quiet-hours config (not per parent); one timezone; schema via `ddl-auto: update`, not migrations.
- A trial is identified by parent phone + student name, so two children with identical names on one phone would collapse into one.
- Student phone is optional; without one, student messages go as an in-app push only.

## Metrics that would show it is working
Payment-to-form and form-to-first-login conversion and time; % of messages delivered on the first channel; undelivered rate; reminders needed per completion; escalation rate; share of students who finish the questions; Day-7 study-log rate.
