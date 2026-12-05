import { test, expect } from '@playwright/test'

test('copia a jornada com os detalhes recolhidos', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('ayla.session', JSON.stringify({
      accessToken: 'test-access', refreshToken: 'test-refresh',
      user: { id: 'test-owner', username: 'pedro', role: 'OWNER', displayName: 'Pedro' },
    }))
    Object.defineProperty(navigator.clipboard, 'writeText', {
      value: async (text) => { window.copiedJourney = text },
    })
  })
  const id = 'trace-finance-1'
  const at = '2026-12-01T14:35:00Z'
  const event = {
    id: 'api-1', request_key: id, kind: 'api', user_id: 'test-owner', user_name: 'Pedro',
    source: 'WEB', action: 'Enviar mensagem', method: 'POST', route: '/api/v1/chat',
    status: 202, duration_ms: 21, occurred_at: at,
  }
  await page.route('**/api/v1/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/auth/me'))
      return route.fulfill({ json: { id: 'test-owner', username: 'pedro', role: 'OWNER', displayName: 'Pedro' } })
    if (path.endsWith('/calendar/reminders') || path.endsWith('/alarms/notifications'))
      return route.fulfill({ json: [] })
    if (path.endsWith('/users')) return route.fulfill({ json: [] })
    if (path.endsWith('/feed')) return route.fulfill({ json: { items: [event], total: 1 } })
    if (path.endsWith('/traces/' + id)) {
      return route.fulfill({
        json: {
          id, user_name: 'Pedro', source: 'WEB', status: 'COMPLETED', duration_ms: 35,
          created_at: at, started_at: at, finished_at: at, delivered_at: at,
          ai_calls: [], related: [event],
          tool_calls: [{
            id: 1, tool_name: 'finance_summary', started_at: at, status: 'SUCCESS', duration_ms: 5,
            payload: '{"view":"EXPENSES","from":"2026-11-30","to":"2026-11-30"}',
            response: '{"success":true,"data":{"expenseCents":1250}}',
          }],
        },
      })
    }
    if (path.endsWith('/ai-usage'))
      return route.fulfill({ json: { totals: {}, byUser: [], byModel: [], daily: [] } })
    if (path.endsWith('/monitoring')) return route.fulfill({ json: { totals: {}, failures: [] } })
    return route.fulfill({ json: { items: [], total: 0 } })
  })
  await page.goto('/monitoramento')
  await page.getByRole('button', { name: 'Jornada', exact: true }).click()
  const journey = page.getByRole('dialog', { name: 'Jornada da chamada' })
  await expect(journey.locator('details')).not.toHaveAttribute('open')
  await journey.getByRole('button', { name: 'Copiar jornada' }).click()
  const copied = await page.evaluate(() => window.copiedJourney)
  for (const detail of ['Jornada da chamada', 'finance_summary', 'Payload', 'Resposta',
    '"expenseCents": 1250', 'POST /api/v1/chat', 'Resposta entregue', `Referência: ${id}`]) {
    expect(copied).toContain(detail)
  }
})
