package io.store.catalog.stock;

import java.util.List;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockReservationRepository extends JpaRepository<StockReservation, StockReservation.Key> {

    @Query("select r from StockReservation r where r.id.orderId = :orderId order by r.id.productId")
    List<StockReservation> findByOrderId(@Param("orderId") long orderId);

    /**
     * Same rows, but locked until the transaction ends. Two releases of the same order run one after the other, so
     * the stock is given back once, not twice.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from StockReservation r where r.id.orderId = :orderId order by r.id.productId")
    List<StockReservation> lockByOrderId(@Param("orderId") long orderId);

    @Modifying
    @Query("delete from StockReservation r where r.id.orderId = :orderId")
    int deleteByOrderId(@Param("orderId") long orderId);
}
