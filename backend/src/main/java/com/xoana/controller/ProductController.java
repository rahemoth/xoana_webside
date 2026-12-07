package com.xoana.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.xoana.dto.ApiResponse;
import com.xoana.model.Product;
import com.xoana.repository.ProductRepository;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductRepository productRepository;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public ProductController(ProductRepository productRepository, ObjectMapper objectMapper, Validator validator) {
        this.productRepository = productRepository;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @GetMapping("/all")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Page<Product>>> getAllProductsForAdmin(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        PageRequest pageable = Pagination.of(page, size, Sort.by("createdAt").descending());
        return ResponseEntity.ok(ApiResponse.success(productRepository.findByDeletedAtIsNull(pageable)));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<Page<Product>>> getAllProducts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String keyword) {
        PageRequest pageable = Pagination.of(page, size, Sort.by("createdAt").descending());
        String selectedCategory = category == null || category.isBlank() ? null : category.trim();
        Page<Product> products;
        if (keyword != null && !keyword.isBlank()) {
            products = productRepository.searchByKeyword(keyword.trim(), selectedCategory, pageable);
        } else if (selectedCategory != null) {
            products = productRepository.findByCategoryAndActiveTrueAndDeletedAtIsNull(selectedCategory, pageable);
        } else {
            products = productRepository.findByActiveTrueAndDeletedAtIsNull(pageable);
        }
        return ResponseEntity.ok(ApiResponse.success(products));
    }

    @GetMapping("/featured")
    public ResponseEntity<ApiResponse<List<Product>>> getFeaturedProducts() {
        return ResponseEntity.ok(ApiResponse.success(productRepository.findByFeaturedTrueAndActiveTrueAndDeletedAtIsNull()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<Product>> getProduct(@PathVariable Long id) {
        return productRepository.findById(id)
                .filter(p -> p.getDeletedAt() == null)
                .filter(Product::isActive)
                .map(p -> ResponseEntity.ok(ApiResponse.success(p)))
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Product>> createProduct(@Valid @RequestBody Product product) {
        if (product.getProductOptions() == null || !product.getProductOptions().hasValidReferences()) {
            return ResponseEntity.badRequest().body(ApiResponse.error("商品规格或组合限制引用了无效的选项"));
        }
        product.setId(null);
        product.setDeletedAt(null);
        product.setVersion(null);
        LocalDateTime now = LocalDateTime.now();
        product.setCreatedAt(now);
        product.setUpdatedAt(now);
        return ResponseEntity.ok(ApiResponse.success(productRepository.save(product)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<ApiResponse<Product>> updateProduct(@PathVariable Long id, @RequestBody Map<String, Object> updates) {
        // The edit form sends the version it loaded; a mismatch means the row changed meanwhile.
        Object expectedVersion = updates.remove("expectedVersion");
        updates.keySet().retainAll(List.of("name", "nameEn", "description", "descriptionEn", "price", "stock",
                "category", "coverImage", "images", "material", "dimensions", "featured", "active", "productOptions"));
        return productRepository.findByIdForUpdate(id)
                .filter(p -> p.getDeletedAt() == null)
                .map(p -> {
                    if (expectedVersion != null && !matchesVersion(p, expectedVersion)) {
                        return ResponseEntity.status(409).body(ApiResponse.<Product>error("商品已被其他人或订单修改，请刷新后重试"));
                    }
                    Product candidate = objectMapper.convertValue(p, Product.class);
                    try {
                        objectMapper.updateValue(candidate, updates);
                    } catch (JsonMappingException exception) {
                        return ResponseEntity.badRequest().body(ApiResponse.<Product>error("商品字段格式不正确"));
                    }
                    if (!validator.validate(candidate).isEmpty()) {
                        return ResponseEntity.badRequest().body(ApiResponse.<Product>error("商品信息不完整或格式不正确"));
                    }
                    if (candidate.getProductOptions() == null || !candidate.getProductOptions().hasValidReferences()) {
                        return ResponseEntity.badRequest().body(ApiResponse.<Product>error("商品规格或组合限制引用了无效的选项"));
                    }
                    candidate.setUpdatedAt(LocalDateTime.now());
                    return ResponseEntity.ok(ApiResponse.success(productRepository.save(candidate)));
                })
                .orElse(ResponseEntity.notFound().build());
    }

    private boolean matchesVersion(Product product, Object expectedVersion) {
        if (!(expectedVersion instanceof Number number) || product.getVersion() == null) {
            return false;
        }
        return product.getVersion().longValue() == number.longValue();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Void>> deleteProduct(@PathVariable Long id) {
        return productRepository.findById(id)
                .map(p -> {
                    if (p.getDeletedAt() == null) {
                        LocalDateTime now = LocalDateTime.now();
                        p.setActive(false);
                        p.setDeletedAt(now);
                        p.setUpdatedAt(now);
                        productRepository.save(p);
                    }
                    return ResponseEntity.ok(ApiResponse.<Void>success("Product deleted", null));
                })
                .orElse(ResponseEntity.notFound().build());
    }
}
