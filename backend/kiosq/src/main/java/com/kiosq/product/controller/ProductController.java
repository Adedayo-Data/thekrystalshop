package com.kiosq.product.controller;

import com.kiosq.product.dto.PublicProductView;
import com.kiosq.product.service.ProductService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/products")
public class ProductController {

    private final ProductService service;

    public ProductController(ProductService service) {
        this.service = service;
    }

    @GetMapping("/{id}")
    public PublicProductView get(@PathVariable("id") String id) {
        return service.getPublic(id);
    }
}
