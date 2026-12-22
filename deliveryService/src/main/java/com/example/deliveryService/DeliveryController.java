package com.example.deliveryService;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/deliveries")
public class DeliveryController {
    private final DeliveryRepository repo;
    public DeliveryController(DeliveryRepository repo) { this.repo = repo; }

    @GetMapping
    public java.util.List<Delivery> getAll() { return repo.findAll(); }
}