import { api } from './http'
import type { ApiResponse } from './http'

import type { Product } from './products'
import type { ContactType } from './profile'

import type {
  ReservationRoundStatus,
  ReservationStatus,
} from './reservations'

export type TradeStatus =
  | 'IN_PROGRESS'
  | 'COMPLETED'
  | 'CANCELLED'

export type TradeRequestType =
  | 'EXTENSION'
  | 'CANCELLATION'

export type TradeCancellationReason =
  | 'MUTUAL_AGREEMENT'
  | 'TIMEOUT'
  | 'ADMIN_CANCELLED'
  | 'ADMIN_OFF_SHELF'
  | 'ACCOUNT_BANNED'

// 卖家发起交易匹配响应

export interface TradeMatchingResponse {
  productId: number
  roundId: number

  roundStatus: ReservationRoundStatus

  reservationId: number
  buyerId: number

  reservationStatus: ReservationStatus

  queuePosition: number

  frozenAt: string
  sellerRespondedAt: string
  matchingDeadline: string

  invitedAt: string
  invitationDeadline: string

  serverTime: string
}

// 买家响应交易邀请

export interface TradeDecisionResponse {
  productId: number
  roundId: number
  reservationId: number

  reservationStatus: ReservationStatus
  roundStatus: ReservationRoundStatus

  tradeId: number | null

  nextInvitedReservationId: number | null
  nextInvitationDeadline: string | null

  matchingDeadline: string
  fulfillmentDeadline: string | null

  serverTime: string
}

// 正式交易详情

export interface TradeDetailResponse {
  tradeId: number
  productId: number
  roundId: number

  sellerId: number
  buyerId: number

  price: number

  status: TradeStatus

  fulfillmentDeadline: string
  createdAt: string
  serverTime: string

  counterpartyContactType: ContactType | null
  counterpartyContactValue: string | null

  sellerConfirmedAt: string | null
  buyerConfirmedAt: string | null
  completedAt: string | null

  extendedAt: string | null

  pendingRequestType: TradeRequestType | null
  pendingRequestBy: number | null
  pendingRequestedAt: string | null
  pendingRequestVersion: number | null

  cancelledAt: string | null
  cancellationReason: TradeCancellationReason | null
  cancellationDetail: string | null
}

// 根据交易 ID 查询个人交易详情

export interface MyTradeDetailResponse {
  productTitle: string
  trade: TradeDetailResponse
}

// 履约确认响应

export interface TradeConfirmationResponse {
  tradeId: number
  productId: number

  status: TradeStatus

  sellerConfirmedAt: string | null
  buyerConfirmedAt: string | null
  completedAt: string | null

  fulfillmentDeadline: string
  serverTime: string
}

// 卖家发起匹配

export async function startMatching(
  productId: number,
  roundId: number,
): Promise<TradeMatchingResponse> {
  const response =
    await api.post<ApiResponse<TradeMatchingResponse>>(
      `/products/${productId}/matching`,
      null,
      {
        params: {
          roundId,
        },
      },
    )

  return response.data.data
}

// 买家接受交易邀请

export async function acceptInvitation(
  productId: number,
  roundId: number,
  reservationId: number,
): Promise<TradeDecisionResponse> {
  const response =
    await api.post<ApiResponse<TradeDecisionResponse>>(
      `/products/${productId}/matching/accept`,
      null,
      {
        params: {
          roundId,
          reservationId,
        },
      },
    )

  return response.data.data
}

// 买家拒绝交易邀请

export async function declineInvitation(
  productId: number,
  roundId: number,
  reservationId: number,
): Promise<TradeDecisionResponse> {
  const response =
    await api.post<ApiResponse<TradeDecisionResponse>>(
      `/products/${productId}/matching/decline`,
      null,
      {
        params: {
          roundId,
          reservationId,
        },
      },
    )

  return response.data.data
}

// 查询当前用户参与的有效正式交易

export async function getMyActiveTrade(
  productId: number,
): Promise<TradeDetailResponse | null> {
  const response =
    await api.get<
      ApiResponse<TradeDetailResponse | null>
    >(
      `/products/${productId}/trade/mine`,
    )

  return response.data.data
}

// 查询交易参与者有权访问的商品详情

export async function getTradingProduct(
  productId: number,
): Promise<Product> {
  const response =
    await api.get<ApiResponse<Product>>(
      `/products/${productId}/trade/product`,
    )

  return response.data.data
}

// 根据交易 ID 查询当前用户参与的交易

export async function getMyTrade(
  tradeId: number,
): Promise<MyTradeDetailResponse> {
  const response =
    await api.get<ApiResponse<MyTradeDetailResponse>>(
      `/trades/${tradeId}`,
    )

  return response.data.data
}

// 确认履约

export async function confirmTrade(
  tradeId: number,
): Promise<TradeConfirmationResponse> {
  const response =
    await api.post<ApiResponse<TradeConfirmationResponse>>(
      `/trades/${tradeId}/confirm`,
    )

  return response.data.data
}