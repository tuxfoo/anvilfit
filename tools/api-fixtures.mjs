// SPDX-License-Identifier: AGPL-3.0-or-later
// Refreshes the Android app's API fixtures (mobile/androidApp/src/test/resources/api) from a dev server
// with fake accounts only: demo@example.com (seed-fake, a member with runs and bookable sessions) and coach@example.com
// (a coach of demo with workouts incl. "Full body A", a program with progression, a followed meal plan, a conversation).
// node tools/api-fixtures.mjs mobile/androidApp/src/test/resources/api
import { writeFileSync } from 'fs';
const out = process.argv[2];
const base = 'http://localhost:8080/api/v1';
const login = async (e, p) => (await (await fetch(`${base}/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email: e, password: p, deviceLabel: 'fixtures' }) })).json()).token;
const demo = await login('demo@example.com', 'demo password');
const coach = await login('coach@example.com', 'coach password');
const get = async (t, p) => (await fetch(`${base}${p}`, { headers: { Authorization: `Bearer ${t}` } })).text();
const today = new Date().toISOString().slice(0, 10);
const save = (n, s) => writeFileSync(`${out}/${n}.json`, JSON.stringify(JSON.parse(s), null, 1));
save('sessions', await get(demo, '/bookings/sessions'));
save('records', await get(demo, '/personal-records'));
save('messages', await get(coach, '/messages'));
const conv = JSON.parse(await get(coach, '/messages'))[0];
save('comments', await get(coach, `/comments?record=${conv.id}&member=${conv.memberId}`));
save('plan-day', await get(coach, `/meal-plans/day?date=${today}`));
save('workouts', await get(coach, '/workouts'));
save('programs', await get(coach, '/programs'));
save('tasks-day', await get(coach, `/tasks/day?date=${today}`));
save('settings', await get(coach, '/settings'));
const w = JSON.parse(await get(coach, '/workouts')).find((x) => x.workout.name === 'Full body A');
save('exercise', await get(coach, `/exercises/${w.workout.items[1].exerciseId}`));
for (const t of [demo, coach]) await fetch(`${base}/auth/logout`, { method: 'POST', headers: { Authorization: `Bearer ${t}` } });
