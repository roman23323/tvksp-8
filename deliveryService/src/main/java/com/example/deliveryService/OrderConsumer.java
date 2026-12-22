package com.example.deliveryService;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

@Service
public class OrderConsumer {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OrderConsumer.class);
    private final DeliveryRepository repo;

    public OrderConsumer(DeliveryRepository repo) {
        this.repo = repo;
        log.info("=== ORDER CONSUMER INITIALIZED ===");
    }

    @KafkaListener(topics = "orders", groupId = "delivery-group")
    public void consume(String message) {
        log.info("=== RECEIVED KAFKA MESSAGE: {} ===", message);
        String[] parts = message.split(":", 2);
        Delivery delivery = new Delivery();
        delivery.orderId = Long.parseLong(parts[0]);
        delivery.address = parts.length > 1 ? parts[1] : "Unknown";
        delivery.status = "IN_PROGRESS";
        repo.save(delivery);
    }
}