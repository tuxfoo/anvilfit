// SPDX-License-Identifier: AGPL-3.0-or-later
import assert from 'node:assert/strict'

const settings = {
  language: 'en', timeZone: 'UTC', units: 'METRIC', profile: null, activityFactor: 1.4,
  maxHrOverride: null, zoneMethod: 'PERCENT_MAX_HR', goalWeightKg: null, shareProgressPhotos: false,
  goals: { weeklyChangeKg: 0, activityMode: { type: 'adaptive' }, floor: { type: 'standard' }, kcalPerKg: 7700 },
  macros: { enabled: false, proteinPct: 25, carbsPct: 50, fatPct: 25, proteinGPerKg: null, goals: {}, limits: {} },
  water: { enabled: true, mode: 'FIXED', fixedMl: 2000, mlPerKg: 30 },
}

export function stub() {
  let signedIn = false
  return async (req, res, { pathname, searchParams: query }) => {
    const path = pathname.slice('/api/v1'.length)
    const route = req.method + ' ' + path
    let raw = ''
    for await (const chunk of req) raw += chunk
    const body = raw && JSON.parse(raw)
    if (process.env.TRACE) console.log(route, query.toString(), body)
    if (route === 'GET /branding') return { name: 'Oak Club' }
    if (route === 'GET /auth/registration') return { open: true, firstUser: false }
    if (route === 'POST /auth/login') {
      assert.equal(body.email, 'kit@example.test')
      signedIn = true
      return { token: 'test-token' }
    }
    assert.ok(signedIn && req.headers.authorization === 'Bearer test-token', 'Unauthenticated ' + route)
    switch (route) {
      case 'POST /auth/logout': signedIn = false; return {}
      case 'GET /me': return { userId: 'kit', email: 'kit@example.test', role: 'ADMIN', isStaff: true, isAdmin: true, bookings: true }
      case 'GET /settings': return settings
      case 'GET /notifications': return { unread: 0, items: [] }
      case 'GET /dashboard/day': return {
        date: query.get('date'), timeZone: 'UTC', profileComplete: false, energy: null, intakeKcal: 0,
        macros: { proteinG: 0, carbsG: 0, fatG: 0, sugarG: 0, fiberG: 0 },
        hydrationMl: 0, waterGoalMl: 2000, steps: 0, restingHr: null, sleep: null, sessions: [],
        latestWeightKg: null, weightTrendKg: null, latestBodyFatPct: null,
      }
      case 'GET /hr/timeline': return {
        from: query.get('from'), to: query.get('to'), points: [], sessions: [], sleeps: [], elevated: [],
        zones: [], maxHr: 190, buckets: null, bucketMinutes: null,
        stats: { restingAvg: null, peak: null, average: null, workoutsWithHr: 0 },
      }
      case 'GET /meal-plans/day': res.statusCode = 204; return
      case 'GET /tasks/day':
      case 'GET /announcements':
      case 'GET /meta/nutrients':
      case 'GET /records':
      case 'GET /me/coaches': return []
      default: throw Error('Unexpected API request: ' + route)
    }
  }
}
