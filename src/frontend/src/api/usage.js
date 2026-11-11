import http from './http'

export async function getUsageSummary(days = 7) {
  const response = await http.get('/usage/summary', { params: { days } })
  return response.data
}

export async function getUsageRecords(limit = 50) {
  const response = await http.get('/usage/records', { params: { limit } })
  return response.data
}
