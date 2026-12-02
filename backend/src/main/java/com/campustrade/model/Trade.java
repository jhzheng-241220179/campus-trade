
package com.campustrade.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class Trade {

    private Long id;
    private Long productId;
    private Long roundId;
    private Long reservationId;
    private Long sellerId;
    private Long buyerId;

    private BigDecimal price;

    private TradeStatus status;

    private LocalDateTime fulfillmentDeadline;

    private Integer version;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }

    public Long getRoundId() {
        return roundId;
    }

    public void setRoundId(Long roundId) {
        this.roundId = roundId;
    }

    public Long getReservationId() {
        return reservationId;
    }

    public void setReservationId(Long reservationId) {
        this.reservationId = reservationId;
    }

    public Long getSellerId() {
        return sellerId;
    }

    public void setSellerId(Long sellerId) {
        this.sellerId = sellerId;
    }

    public Long getBuyerId() {
        return buyerId;
    }

    public void setBuyerId(Long buyerId) {
        this.buyerId = buyerId;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    public TradeStatus getStatus() {
        return status;
    }

    public void setStatus(TradeStatus status) {
        this.status = status;
    }

    public LocalDateTime getFulfillmentDeadline() {
        return fulfillmentDeadline;
    }

    public void setFulfillmentDeadline(
            LocalDateTime fulfillmentDeadline
    ) {
        this.fulfillmentDeadline = fulfillmentDeadline;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
        private LocalDateTime sellerConfirmedAt;
    private LocalDateTime buyerConfirmedAt;
    private LocalDateTime completedAt;

    public LocalDateTime getSellerConfirmedAt() {
        return sellerConfirmedAt;
    }

    public void setSellerConfirmedAt(
            LocalDateTime sellerConfirmedAt
    ) {
        this.sellerConfirmedAt = sellerConfirmedAt;
    }

    public LocalDateTime getBuyerConfirmedAt() {
        return buyerConfirmedAt;
    }

    public void setBuyerConfirmedAt(
            LocalDateTime buyerConfirmedAt
    ) {
        this.buyerConfirmedAt = buyerConfirmedAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(
            LocalDateTime completedAt
    ) {
        this.completedAt = completedAt;
    }
}
