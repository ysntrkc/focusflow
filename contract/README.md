# Timer contract
Each file in `timer/` is a JSON array of steps in execution order.
Start with a fresh idle timer, no applied commands, and the default settings.
`at` is the server time as a UTC ISO-8601 instant.
Steps stay in execution order when a case uses earlier timestamps to model clock skew.
Each step has a timer HTTP `command` object, `"expire": true`, or `"presence": true`.
Apply expiry first. Commands and presence then record attendance while running.
Skip a replay of an accepted command ID or apply the command. A presence step returns 204
without changing the version apart from any expiry in that step.
`expect` names the snapshot fields and status code to check. An omitted field is unchecked.
`expect.storedSessions` lists storage effects from this step, including expiry.
Sessions in that list can check their ID, timestamps, outcome, attendance cutoff, intent, focused seconds and ordered segments.
The API runs each file through the pure machine with an in-memory command replay window.
