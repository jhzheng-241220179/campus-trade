import { api } from './http'
import type { ApiResponse } from './http'

import type {
  TradeNegotiationResponse,
} from './tradeNegotiation'

export interface AdminTradeCancelRequest {
  reason: string
}

export async function adminCancelTrade(
  tradeId: number,
  reason: string,
): Promise<TradeNegotiationResponse> {
  const request: AdminTradeCancelRequest = {
    reason: reason.trim(),
  }

  const response =
    await api.post<ApiResponse<TradeNegotiationResponse>>(
      `/admin/trades/${tradeId}/cancel`,
      request,
    )

  return response.data.data
}