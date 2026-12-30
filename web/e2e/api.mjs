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
  const pixel = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=', 'base64')
  const pictures = new Map([['river', pixel], ['kit', pixel]])
  let signedIn = false
  const records = new Map()
  const member = { id: 'river', picture: 'river-1', displayName: 'River Pike', email: 'river@example.test' }
  const author = { id: 'kit', picture: 'kit-1', displayName: 'Kit', email: 'kit@example.test' }
  const messages = Array.from({ length: 51 }, (_, i) => ({
    id: 'note-' + i, recordId: 'thread', author: member, mine: false, photos: [],
    body: i ? 'Walk number ' + i : 'First walk',
    createdAt: new Date(Date.UTC(2026, 11, 16, 9, i)).toISOString(),
  }))
  // A stale inline reference has no matching attachment. Any media request for it fails the stub.
  messages[49].body += '\n![Old photo](photo:00000000-0000-4000-8000-000000000001)'
  let uploadedFiles = 0
  let unread = 1
  const reactions = {}
  const members = [member, ...Array.from({ length: 9 }, (_, i) => ({
    id: 'member-' + i, displayName: 'Walker ' + i, email: 'walk' + i + '@example.test',
  }))]
  const chat = { groupId: 'oak', name: 'Oak Walkers', isCoach: true, members: members.length, unread: 0, lastAt: null }
  const posts = []
  // Behind "Show older posts".
  const olderPosts = []
  function post(id, body) {
    return {
      id, body, author: { id: 'kit', picture: author.picture, name: 'Kit', coach: true }, mine: true, photos: [],
      createdAt: '2026-12-16T12:00:00Z', reactions: [], comments: [],
    }
  }
  function addOlderPosts() {
    for (const n of [2, 1]) olderPosts.push({ ...post('old-' + n, 'Older walk ' + n), createdAt: `2026-12-0${n}T12:00:00Z` })
  }
  async function handle(req, res, { pathname, searchParams: query }) {
    assert.ok(pathname.startsWith('/api/v1/'), 'Unexpected API path ' + pathname)
    const path = pathname.slice('/api/v1'.length)
    const route = req.method + ' ' + path
    const chunks = []
    for await (const chunk of req) chunks.push(chunk)
    const raw = Buffer.concat(chunks)
    const body = raw.length && path !== '/me/picture' && path !== '/media/files' && path !== '/media' && JSON.parse(raw.toString())
    if (process.env.TRACE) console.log(req.method, req.url)
    if (route === 'GET /branding') return { name: 'Oak Club' }
    if (route === 'GET /auth/registration') return { open: true, firstUser: false }
    if (route === 'POST /auth/login') {
      assert.equal(body.email, 'kit@example.test')
      assert.equal(body.password, 'imaginary-password')
      signedIn = true
      return { token: 'test-token' }
    }
    assert.ok(signedIn && ['Bearer test-token', 'Bearer renewed-token', 'Bearer other-token'].includes(req.headers.authorization), 'Unauthenticated ' + route)
    if (route === 'POST /media/files') {
      assert.equal(query.get('name'), 'session notes.txt')
      assert.equal(raw.toString(), 'Walk together')
      if (handle.rejectFile) {
        handle.rejectFile = false
        res.statusCode = 413
        return { code: 'file_too_large', params: { limit: '5' } }
      }
      handle.attachment = raw
      res.statusCode = 201
      return { id: ++uploadedFiles === 1 ? 'notes' : 'notes-' + uploadedFiles, name: query.get('name'), type: 'text/plain', size: raw.length }
    }
    // Group pictures belong to the sender. Direct messages use the conversation member.
    if (route === 'POST /media') {
      assert.equal(query.get('member'), handle.groupPhoto ? null : member.id)
      assert.ok(raw.subarray(1, 4).toString() === 'PNG', 'Expected the pasted PNG')
      handle.picture = raw
      res.statusCode = 201
      return { id: '0c0ffee0-0000-4000-8000-00000000beef', width: 1, height: 1 }
    }
    if (route === 'GET /media/0c0ffee0-0000-4000-8000-00000000beef') {
      assert.equal(query.get('member'), handle.groupPhoto ? null : member.id)
      res.setHeader('Content-Type', 'image/png')
      return handle.picture
    }
    if (route === 'GET /media/files/notes') {
      assert.equal(query.get('member'), member.id)
      res.setHeader('Content-Type', 'text/plain')
      return handle.attachment
    }
    if (route === 'PUT /me/picture') { pictures.set('kit', raw); author.picture = 'kit-2'; return { id: author.picture } }
    if (route === 'DELETE /me/picture') { pictures.delete('kit'); author.picture = null; res.statusCode = 204; return }
    if (route.startsWith('GET /profile-pictures/')) {
      const picture = pictures.get(path.split('/').at(-1))
      assert.ok(picture, 'Unexpected picture request for ' + path)
      assert.equal(query.get('v'), path.endsWith('/kit') ? author.picture : member.picture)
      handle.lastPicture = query.get('v')
      res.setHeader('Content-Type', 'image/png')
      return picture
    }
    if (req.method === 'GET' && path.startsWith('/records/') && records.has(path.slice(9))) return records.get(path.slice(9))
    // A workout left out of the personal records (a drive saved as a run).
    if (route === 'GET /records/left-drive') return {
      id: 'left-drive', kind: 'exercise_session', provenance: { origin: 'com.example.fake' }, version: 1, deleted: false,
      startTime: '2026-12-20T08:00:00Z', endTime: '2026-12-20T08:30:00Z', payload: { type: 'RUNNING', title: 'Fake drive' },
    }
    switch (route) {
      case 'POST /auth/logout':
        signedIn = false
        handle.loggedOut = true
        return {}
      case 'GET /version': return { version: '9.9.9', commit: 'fedcba9876543' }
      case 'GET /me':
        if (req.headers.authorization === 'Bearer other-token') return { userId: 'other', email: 'other@example.test', role: 'MEMBER', isStaff: false, isAdmin: false }
        return { userId: 'kit', picture: author.picture, email: 'kit@example.test', role: 'ADMIN', isStaff: true, isAdmin: true, bookings: true }
      case 'POST /sync/changes': {
        if (handle.expire) {
          handle.expire = signedIn = false
          res.statusCode = 401
          return { error: 'Expired' }
        }
        const accepted = body.changes.map(change => {
          const prior = records.get(change.id)
          if (prior) assert.equal(change.baseVersion, prior.version)
          const record = {
            deleted: false, ...change, version: (prior?.version ?? 0) + 1, seq: handle.writes.length + 1,
            updatedAt: '2026-12-16T12:00:00Z', updatedBy: 'kit',
          }
          records.set(record.id, record)
          handle.writes.push(record)
          return record
        })
        return { accepted, rejected: [], staleBase: [], unchanged: [] }
      }
      case 'GET /records': {
        const kinds = query.get('kinds')?.split(',')
        return [...records.values()].filter(r => !r.deleted && (!kinds || kinds.includes(r.kind))
          && Date.parse(r.endTime ?? r.startTime) >= Date.parse(query.get('from'))
          && Date.parse(r.startTime) < Date.parse(query.get('to')))
      }
      case 'GET /comments/counts': return {}
      case 'GET /coach/tasks': return []
      case 'GET /coach/tasks/progress': return [{ task: { id: 'walk', title: 'Daily walk' }, done: [], notDone: [], notShared: [member] }]
      case 'GET /coach/members': return members
      case 'GET /chats': return [chat]
      case 'GET /chats/oak':
        if (query.get('before')) return { chat, posts: olderPosts, more: false }
        return { chat, posts, more: olderPosts.length > 0 }
      case 'PUT /chats/oak/messages/old-1': {
        const message = olderPosts.find(p => p.id === 'old-1')
        Object.assign(message, { body: body.body, editedAt: '2026-12-16T12:01:00Z' })
        return message
      }
      case 'POST /chats/oak/posts':
        handle.postAttempts++
        if (handle.rejectPost) {
          handle.rejectPost = false
          res.statusCode = 400
          return { error: 'Please retry this post' }
        }
        posts.unshift(post('post-' + posts.length, body.body))
        return posts[0]
      case 'POST /chats/oak/posts/post-0/comments':
        handle.replyPhotos = body.photos
        posts[0].comments.push({ ...post('reply-' + posts[0].comments.length, body.body), files: body.files, photos: body.photos })
        return posts[0].comments.at(-1)
      case 'GET /messages': return [{ id: 'thread', with: member, memberId: member.id, unread, last: messages.at(-1) },
        { id: 'second', with: members[1], memberId: members[1].id, unread: 0 }]
      case 'GET /comments':
        if (query.get('record') === 'second') return []
        if (query.get('record') === 'day-thread' || query.get('record') === 'left-drive' || records.has(query.get('record'))) return []
        assert.equal(query.get('record'), 'thread')
        assert.equal(query.get('member'), member.id)
        unread = 0
        return messages
      case 'POST /comments': {
        assert.equal(body.recordId, 'thread')
        const message = { ...body, author, id: messages.some(m => m.id === 'sent') ? 'sent-' + messages.length : 'sent', mine: true, createdAt: '2026-12-16T11:59:00Z' }
        messages.push(message)
        return message
      }
      case 'PUT /comments/sent':
        return Object.assign(messages.at(-1), { body: body.body, editedAt: '2026-12-16T12:00:00Z' })
      case 'GET /reactions':
        return Object.fromEntries(query.get('targets').split(',').map(id => [id, reactions[id] ?? []]))
      case 'PUT /reactions':
        assert.equal(body.targetId, 'sent')
        assert.equal(body.on, true)
        reactions.sent = [{ emoji: body.emoji, count: 1, mine: true, who: [author] }]
        return reactions.sent
      case 'GET /food/recent':
      case 'GET /food/favourites': return []
      case 'GET /settings':
        if (query.has('member')) return {
          timeZone: 'Pacific/Auckland', units: 'IMPERIAL', hiddenFromCoaches: ['sleep'],
          shareProgressPhotos: false, fasting: { enabled: false },
        }
        return handle.savedSettings ?? settings
      case 'GET /days/thread': return { id: 'day-thread' }
      case 'PUT /settings/changes': {
        if (handle.rejectSettings) {
          res.statusCode = 400
          return { error: 'Settings unavailable' }
        }
        const next = { ...(handle.savedSettings ?? settings), ...body.set }
        for (const [key, fields] of Object.entries(body.merge ?? {})) next[key] = { ...next[key], ...fields }
        for (const key of ['hiddenFromCoaches', 'mutedMemberKinds', 'pushOff']) {
          assert.ok(!(key in (body.set ?? {})), 'Change individual entries of ' + key)
          if (!body.add?.[key] && !body.remove?.[key]) continue
          const words = new Set(next[key])
          for (const word of body.add?.[key] ?? []) words.add(word)
          for (const word of body.remove?.[key] ?? []) words.delete(word)
          next[key] = [...words]
        }
        handle.lastSettingsChange = body
        handle.savedSettings = next
        return next
      }
      case 'GET /notifications': return { unread: 0, items: [] }
      case 'GET /dashboard/day':
        handle.dayMember = query.get('member')
        return {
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
      // No heart rate or route recorded during the left-out workout: the dialog says so.
      case 'GET /dashboard/workout': res.statusCode = 404; return { error: 'no such workout' }
      case 'GET /personal-records': return { records: [], excluded: [{ workoutId: 'left-drive', title: 'Fake drive', start: '2026-12-20T08:00:00Z' }] }
      case 'GET /exercises': return { total: 0, items: [] }
      case 'GET /bookings/feed': return { active: false }
      case 'GET /me/storage': return { usedBytes: 0, quotaBytes: null }
      case 'GET /community-rules': return { text: 'Be kind', isDefault: false, changedAt: null }
      case 'GET /admin/settings': return {
        registrationOpen: true, photoQuotaMb: 10, foodLookup: false, bookings: true,
        map: { enabled: false, tileUrl: '', attribution: '', maxZoom: 18 },
      }
      case 'POST /goals/preview': return { weightKg: null, bmr: null, target: null, tdee: null, macroTargets: null, missing: 'profile' }
      case 'GET /account/email': return { address: 'kit@example.test', verified: false, serverSends: false }
      case 'GET /account/two-factor': return { enabled: false, recoveryCodesLeft: 0 }
      case 'GET /admin/email': return {
        settings: { enabled: false, host: '', port: 587, security: 'starttls', username: null, from: '', fromName: null, siteUrl: '' },
        passwordSet: false, passwordEncrypted: false,
      }
      case 'GET /admin/storage': return {}
      case 'GET /admin/users/search': return { total: 0, users: [] }
      case 'GET /meal-plans':
        handle.planMember = query.get('member')
        return []
      case 'GET /energy/days':
      case 'GET /coach/groups':
      case 'GET /coach/coaches':
      case 'GET /workouts':
      case 'GET /programs':
      case 'GET /bookings/sessions':
      case 'GET /account/sessions':
      case 'GET /blocks':
      case 'GET /coach/overview':
      case 'GET /invites':
      case 'GET /account/passkeys':
      case 'GET /admin/reports':
      case 'GET /coach/announcements':
      case 'GET /admin/users':
      case 'GET /admin/groups':
      case 'GET /admin/assignments':
      case 'GET /push/subscriptions':
      case 'GET /hr/insights':
      case 'GET /meta/nutrients':
      case 'GET /tasks/day':
      case 'GET /announcements':
      case 'GET /me/coaches': return []
      default: throw Error('Unexpected API request: ' + route)
    }
  }
  return Object.assign(handle, { addOlderPosts, messages, writes: [], loggedOut: false, expire: false, rejectPost: false, postAttempts: 0 })
}
