import { api } from './http'
import type { ApiResponse } from './http'

import type {
  TradeStatus,
  TradeCancellationReason,
} from './trades'

export interface TradeListItemResponse {
  tradeId: number
  productId: number
  productTitle: string

  sellerId: number
  buyerId: number

  price: number
  status: TradeStatus

  createdAt: string
  fulfillmentDeadline: string

  sellerConfirmedAt: string | null
  buyerConfirmedAt: string | null

  completedAt: string | null
  cancelledAt: string | null

  cancellationReason:
    TradeCancellationReason | null
}

export interface PageResponse<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export interface TradePageQuery {
  status?: TradeStatus
  page?: number
  size?: number
}

export async function getMyTrades(
  query: TradePageQuery = {},
): Promise<PageResponse<TradeListItemResponse>> {
  const response = await api.get<
    ApiResponse<PageResponse<TradeListItemResponse>>
  >(
    '/trades/mine',
    {
      params: query,
    },
  )

  return response.data.data
}

export async function getAdminTrades(
  query: TradePageQuery = {},
): Promise<PageResponse<TradeListItemResponse>> {
  const response = await api.get<
    ApiResponse<PageResponse<TradeListItemResponse>>
  >(
    '/admin/trades',
    {
      params: query,
    },
  )

  return response.data.data
}