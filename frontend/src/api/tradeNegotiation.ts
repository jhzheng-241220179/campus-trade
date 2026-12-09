import { api } from './http'
import type { ApiResponse } from './http'

import type {
  TradeStatus,
  TradeRequestType,
  TradeCancellationReason,
} from './trades'

export type NegotiationKind =
  | 'extension'
  | 'cancellation'

export type NegotiationAction =
  | 'request'
  | 'accept'
  | 'reject'
  | 'withdraw'

export interface TradeNegotiationResponse {
  tradeId: number
  productId: number

  status: TradeStatus

  fulfillmentDeadline: string
  extendedAt: string | null

  pendingRequestType: TradeRequestType | null
  pendingRequestBy: number | null
  pendingRequestedAt: string | null
  pendingRequestVersion: number | null

  cancelledAt: string | null
  cancellationReason: TradeCancellationReason | null
  cancellationDetail: string | null

  serverTime: string
}

export async function negotiateTrade(
  tradeId: number,
  kind: NegotiationKind,
  action: NegotiationAction,
  requestVersion?: number,
): Promise<TradeNegotiationResponse> {
  if (
    action !== 'request' &&
    (
      requestVersion === undefined ||
      !Number.isSafeInteger(requestVersion) ||
      requestVersion <= 0
    )
  ) {
    throw new Error('协商申请版本无效')
  }

  const response =
    await api.post<ApiResponse<TradeNegotiationResponse>>(
      `/trades/${tradeId}/${kind}/${action}`,
      null,
      {
        params:
          action === 'request'
            ? {}
            : { requestVersion },
      },
    )

  return response.data.data
}