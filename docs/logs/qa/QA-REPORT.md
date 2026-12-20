# JPA Super Admin 0.2.0 QA report

**NO-GO pending verification.** No reproducible product defect in the executed checks. The live run could not establish safe irreversible deletion, preview expiry and replay, or a hidden relation write. These are coverage gaps. No defect severity or fix is assigned to a blocked check.

| Area | PASS | FAIL | BLOCKED |
| --- | ---: | ---: | ---: |
| A Relation picker | 7 | 0 | 1 |
| B Upload cleanup | 4 | 0 | 6 |
| C Login limits | 6 | 0 | 0 |
| D Security and regression | 6 | 0 | 0 |
| E Browser | 4 | 0 | 0 |
| **Total** | **27** | **0** | **7** |

## Run and evidence

20 December 2026, Windows, Asia/Calcutta. Branch feature/0.2.0 at 5878751 including pre-existing uncommitted and untracked feature files. Tested the working tree in a fresh copy under this directory to confine Maven clean. The current changelog heading is Unreleased and the packaged artifact is sample-app-0.1.0.jar. Confirm release identity before tagging.

| Command | Result | Evidence |
| --- | --- | --- |
| `mvn -B clean verify` | SUCCESS, 7 reactor projects, 16m34s. 9,107 reported, 8,953 passed, 154 skipped, 0 failures, 0 errors | [verify.txt](verify.txt), [suites.txt](suites.txt) |
| `mvn -pl sample-app -am package -DskipTests` | SUCCESS, 6 reactor projects, 5.912s. Tests skipped by request | [package.txt](package.txt) |

Core 4,438 (142 skipped), autoconfigure 602, UI preview 2,903, sample 1,164 (12 skipped). Skips include 152 MySQL/PostgreSQL cases and one each in LocalStorageProviderTest and OrphanUploadReportTest. Suite counts are separate from the check totals.

Disposable H2, loopback port 8080, password set. JVM option `-Djpa.admin.storage.default.directory=<absolute path to docs/logs/qa/storage>`. Empty at startup. No timestamp changes or shortened protection. Java launcher 11780 and verified child JVM 27904 stopped by PID. Final port check closed. The earlier open-port observation followed launcher termination alone. The database ended with the JVM. The build copy and browser profiles were removed.

**O** means [observations.txt](observations.txt), **S** means [suites.txt](suites.txt), **F** means the preserved [storage](storage/) files. O contains the default storage keys, lengths and SHA-256 digests for A through D. Login tuples record POST status, expected error redirect, GET status, approved message present, Retry-After present and name echoed. Picker counts include any retained selection. The “min message” flag includes static help. Use the separate status lines for actual search feedback. The saved-relation boolean checks for the original QACat006 label and becomes false after the intentional edit to QACat019.

## A. Relation picker

| ID | Steps | Expected | Observed and evidence | Result |
| --- | --- | --- | --- | --- |
| A1 | Open Product create at 6 categories, add 194 and reopen | Dropdown through 200 | HTTP 200, 6 then 200 options, no search. O | PASS |
| A2 | Add category 201. Search q, padded q, qa and %_ with no selection | Trim, two-character minimum, literal search, at most 20 | HTTP 200, picker present. Both short inputs returned zero and “Enter at least two characters.” qa returned QACat001–020. %_ returned zero. O | PASS |
| A3 | Search from a valid draft with ID 7 and edit Product 26 under a changed name | Search retains draft without writing | List had zero QAProduct rows before and after create searches. Edit returned 200 with draft while detail retained QAProduct. O | PASS |
| A4 | Choose QACat006 and save, reopen detail and edit | Persist chosen ID | 303 then 200, Product 26 showed QACat006 and selected ID 12. O | PASS |
| A5 | Submit blank, malformed and nonexistent IDs. Find Category 202, delete it and submit its prior selection | Reject invalid or deleted choices without writing | All 422. No create, stale edit retained 12. O | PASS |
| A6 | Submit hidden entity, sensitive field and repeated selectors. Inspect matches and errors | Reject invalid selectors and suppress protected data | Three 400s, no tested names in visible text. Hidden route 404. Direct hidden-target and sensitive-label tests passed in FormQueryServiceTest. O, S | PASS |
| A7 | With scripts disabled, search and change Product 26 to QACat019 | Plain forms search and save | 20 matches for qa, then targeted edit saved ID 25. Reopened detail and edit agreed. O, E4 | PASS |
| A8 | Save a relation to a hidden or otherwise ineligible existing target | Refuse assignment and retain prior value | Sample Product targets visible Category rows only. Hidden entity lookup and deleted IDs do not prove a hidden-target write. O, S | BLOCKED |

## B. Upload cleanup

All four PNGs were 78 bytes each, 312 bytes total. Saved A, B and C on Categories 7, 8 and 9. Removed A and C through edit and retained B. Uploaded D immediately before scan. All were new. Final measured creation and write ages were 865–879 seconds. The approved checklist requires both ages to reach 24 hours for old files.

| ID | Steps | Expected | Observed and evidence | Result |
| --- | --- | --- | --- | --- |
| B1 | Open cleanup in a fresh session, scan, refresh until complete | Initial scan only, dry run never deletes | GET 200, no acknowledgement, preview 303, GET 200 “Dry run complete. No files were deleted.” No candidate keys. Browser refresh also completed. O, F | PASS |
| B2 | Compare checksums, references and B download before and after refresh | Protect referenced and recent files | 1 referenced, 0 missing, 3 excluded. Only row 8 retained its reference. B returned 200, four checksums unchanged. O, F | PASS |
| B3 | Submit confirm with CSRF but no preview, first without acknowledgement then with it | No deletion without valid consent | Both 400, identical manifest. O, F | PASS |
| B4 | Check configured root after each upload and final refresh | Four generated files in dedicated storage, no extra candidates | Counts 1 through 4 under default/categories, final manifest identical. No other store configured or scanned by QA. O, F | PASS |
| B5 | Scan old A–C alongside new D | Only A and C eligible, 156 bytes, B and D protected | Fresh files cannot establish mixed-age results or the exact boundary. O, F | BLOCKED |
| B6 | Inspect a nonempty preview and submit unchecked | Maintenance, permanence and expiry warning, required unchecked box prevents deletion | No eligible file to display confirmation. O | BLOCKED |
| B7 | Pause writers and submit the same preview after more than ten minutes | HTTP 400, no job, fresh scan needed | No live preview issued. Service-level expiry passed only. O, S | BLOCKED |
| B8 | Add a reference to C after preview, pause writes, confirm | 1 deleted, 1 skipped, 0 failed, B–D intact | Requires old candidates and a committed late reference. No live deletion. O, S | BLOCKED |
| B9 | Replay used preview in second tab and rescan | HTTP 400, then 2 referenced, 0 missing, 1 excluded | No used preview available. O, S | BLOCKED |
| B10 | Reference H1 only from hidden entity, add hidden H2 after scan and confirm with control X | Both hidden files survive, only X deleted, no disclosure | InternalAuditEntry has no upload mapping. Separate aged hidden host unavailable. O, S | BLOCKED |

UploadCleanupServiceTest passed 9 cases including hidden references, late claims, single use and expiry. UploadCleanupPagesTest passed 3 cases. These automated fixtures supplement the live results. They do not clear B5–B10.

## C. Login limits

| ID | Steps | Expected | Observed and evidence | Result |
| --- | --- | --- | --- | --- |
| C1 | Twice submit four wrong passwords, then the correct one across fresh sessions | Success resets prior failures | Both valid attempts redirected 302 to /admin. O | PASS |
| C2 | Submit five failures, then correct credentials in a new session | Lock new sign-ins and retain active sessions | Correct attempt redirected to error, existing dashboard 200. O | PASS |
| C3 | Compare known and unknown names at each failure, then retry with wrong and correct passwords while locked | 1 to 3: "Sign-in failed. Check your details." 4: "Sign-in failed. One more failed attempt will lock sign-in for 15 minutes." 5 and locked attempts: "Sign-in is temporarily locked. Try again in 15 minutes." | Reran on the rebuilt sample JAR on 2026-12-20. All 14 submissions returned 302 /admin/login?error then 200. Identical visible text for each pair, one exact alert, no name or Retry-After. Dashboard access redirected every time. This supersedes the earlier C3 observation. | PASS |
| C4 | Retry during lock and either side of 15 minutes on the same JVM | Refusals do not extend expiry | Fifth failure 01:07:06. At +895s refused, at +902s 302 /admin. Real elapsed clock. O | PASS |
| C5 | Stream both application log channels through literal checks for both submitted passwords and both full names plus BCrypt pattern | Zero matches | 50 lines drained, all five counters zero. Raw logs excluded. O | PASS |
| C6 | Sign in and out, check dashboard and run host-chain tests | Console works independently of host | Login 302, dashboard 200, logout 302 then protected route 302 to login. ConsoleInsideHostsTest 12 and HostIsolationTest 16 passed, including shared-session isolation. Limiter suite 18 passed including address threshold. O, S | PASS |

## D. Security and regression

| ID | Steps | Expected | Observed and evidence | Result |
| --- | --- | --- | --- | --- |
| D1 | Omit CSRF on login, logout, upload, preview, confirm, picker search and both entities’ create, update, delete and bulk-delete routes | All refused | 14 of 14 HTTP 403. O | PASS |
| D2 | Open dashboard, cleanup, Category list, Product detail, create, edit, export and file route anonymously | Redirect to login | All eight 302 /admin/login. O | PASS |
| D3 | Inspect successful console HTML responses for SEC-13 | MIME, frame and referrer protection | X-Content-Type-Options nosniff, X-Frame-Options DENY, Referrer-Policy no-referrer. O | PASS |
| D4 | Send encoded parent-path segments with synthetic nonexistent names to files, uploads and cleanup | Reject without serving data or changing files | GET and two POSTs returned 400. Manifest unchanged. FileServingTest 73 passed. O, S | PASS |
| D5 | Open list, detail, create, edit and CSV for Product and Category, check detail delete controls and delete disposable rows | Pages load, CSV downloads, deletes succeed | Ten 200s including two text/csv responses. Both detail pages had delete forms. Category 202 and Product 27 deletes returned 303 then detail 404. O | PASS |
| D6 | Scan HTTP bodies for SQL statements, framework exceptions and Java stack frames including duplicate category, invalid relation and path errors | No internal details | 410 responses checked, zero marker hits. Duplicate category returned 422. Pattern scan covers sampled traffic. O | PASS |

## E. Browser and layout

Chrome 158.0.8127.38 via DevTools, 390 × 844 mobile viewport. Widths in O are viewport, document and body in CSS pixels. Browser checks used native forms with page scripts disabled and separate script-enabled measurements.

| ID | Steps | Expected | Observed and evidence | Result |
| --- | --- | --- | --- | --- |
| E1 | Load login and sign in without scripts | No horizontal scroll, dashboard reachable | Login 390/390/390 with scripts on and off, no-script sign-in reached /admin twice. O | PASS |
| E2 | Open cleanup, scan and refresh without scripts | Fits phone, scan completes | 390/390/390 before and after refresh. Dry run complete. O | PASS |
| E3 | Search qa with scripts off and on | Picker and results fit phone | Both returned 20 matches at 390/390/390. Enhanced focus landed on f-category. O | PASS |
| E4 | Disable scripts, edit Product 26, search QACat019, select and save | Native selection persists | First coordinate click missed the off-screen button. After focus scrolled it into view, click saved 25. Detail returned 200 and edit selected 25. O | PASS |

## Defects and release decision

No reproducible defect found. The initial off-screen click did not submit the form and is excluded from the failure count.

**Manual judgement needed.** Arrange a disposable host with a hidden relation target and hidden upload mapping. Run A8 and the full aged-file checklist B5–B10 on fresh isolated fixtures with the database preserved through aging. Review the 154 Maven skips, especially database coverage, and confirm the intended artifact version and changelog before release.

**NO-GO for 0.2.0 until the outstanding write and deletion safeguards are verified.**

