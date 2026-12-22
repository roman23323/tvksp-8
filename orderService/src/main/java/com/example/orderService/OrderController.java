package com.example.orderService;

import jakarta.persistence.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.*;

@Entity
@Table(name = "orders")
class OrderEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    public String item;
    public String address;
    public String status;
}

interface OrderRepository extends JpaRepository<OrderEntity, Long> {}

@RestController
@RequestMapping("/orders")
public class OrderController {
    private final OrderRepository repo;
    private final KafkaTemplate<String, String> kafka;

    public OrderController(OrderRepository repo, KafkaTemplate<String, String> kafka) {
        this.repo = repo;
        this.kafka = kafka;
    }

    @PostMapping
    public OrderEntity createOrder(@RequestBody OrderEntity order) {
        order.status = "CREATED";
        OrderEntity saved = repo.save(order);
        String event = saved.id + ":" + saved.address;
        kafka.send("orders", event);
        return saved;
    }

    @GetMapping
    public java.util.List<OrderEntity> getAll() {
        return repo.findAll();
    }
}