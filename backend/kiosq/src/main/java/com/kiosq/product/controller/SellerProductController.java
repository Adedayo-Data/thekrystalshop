package com.kiosq.product.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.FeeProperties;
import com.kiosq.product.dto.SellerProductView;
import com.kiosq.product.dto.ValidatedProduct;
import com.kiosq.product.service.CloudinaryImageUrlValidator;
import com.kiosq.product.service.CloudinaryProperties;
import com.kiosq.product.service.ProductInputValidator;
import com.kiosq.product.service.SellerProductService;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in seller's products. The seller id comes only from the JWT. */
@RestController
@RequestMapping("/api/v1/seller/products")
public class SellerProductController {

    private static final int BATCH_MAX = 20;

    private final SellerProductService service;
    private final ProductInputValidator validator;

    public SellerProductController(SellerProductService service, CloudinaryProperties cloudinary,
                                   FeeProperties fees) {
        this.service = service;
        this.validator = new ProductInputValidator(fees.getMaxOrderKobo(),
                new CloudinaryImageUrlValidator(cloudinary.getCloudName()));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public SellerProductView create(@AuthenticationPrincipal SellerPrincipal seller, @RequestBody JsonNode body) {
        ValidatedProduct v = validator.validate(body, "", false);
        return service.createAll(seller.id(), List.of(v)).get(0);
    }

    @PostMapping(value = "/batch", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public List<SellerProductView> batch(@AuthenticationPrincipal SellerPrincipal seller,
                                         @RequestBody JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Request body must be a JSON object");
        }
        JsonNode arr = body.get("products");
        if (arr == null || !arr.isArray() || arr.size() < 1 || arr.size() > BATCH_MAX) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "products must be a list of 1 to " + BATCH_MAX + " items");
        }
        List<ValidatedProduct> items = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            JsonNode item = arr.get(i);
            if (!item.isObject()) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "products[" + i + "] must be an object");
            }
            items.add(validator.validate(item, "products[" + i + "].", false));
        }
        return service.createAll(seller.id(), items);
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SellerProductView update(@AuthenticationPrincipal SellerPrincipal seller, @PathVariable String id,
                                    @RequestBody JsonNode body) {
        ValidatedProduct v = validator.validate(body, "", true);
        return service.update(seller.id(), id, v);
    }

    @GetMapping
    public List<SellerProductView> list(@AuthenticationPrincipal SellerPrincipal seller) {
        return service.list(seller.id());
    }
}
