package com.tomato.live.restaurant.controller;

import com.tomato.live.restaurant.dto.MenuItemRequest;
import com.tomato.live.restaurant.dto.MenuItemResponse;
import com.tomato.live.restaurant.dto.RestaurantRequest;
import com.tomato.live.restaurant.dto.RestaurantResponse;
import com.tomato.live.restaurant.service.RestaurantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/restaurants")
@Tag(name = "Restaurants")
public class RestaurantController {
    private final RestaurantService restaurantService;

    public RestaurantController(RestaurantService restaurantService) {
        this.restaurantService = restaurantService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Create a restaurant owned by the authenticated restaurant")
    public RestaurantResponse create(
            @Valid @RequestBody RestaurantRequest request,
            Authentication authentication) {
        return restaurantService.create(request, authentication);
    }

    @GetMapping
    @Operation(summary = "Browse available restaurants")
    public List<RestaurantResponse> findAll() {
        return restaurantService.findAll();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get an available restaurant")
    public RestaurantResponse findById(@PathVariable UUID id) {
        return restaurantService.findById(id);
    }

    @PutMapping("/{id}")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Update a restaurant owned by the authenticated restaurant")
    public RestaurantResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody RestaurantRequest request,
            Authentication authentication) {
        return restaurantService.update(id, request, authentication);
    }

    @PostMapping("/{id}/menu")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Add a menu item")
    public MenuItemResponse addMenuItem(
            @PathVariable UUID id,
            @Valid @RequestBody MenuItemRequest request,
            Authentication authentication) {
        return restaurantService.addMenuItem(id, request, authentication);
    }

    @GetMapping("/{id}/menu")
    @Operation(summary = "View available restaurant menu items")
    public List<MenuItemResponse> getMenu(@PathVariable UUID id) {
        return restaurantService.getMenu(id);
    }

    @PutMapping("/{id}/menu/{itemId}")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Update a menu item")
    public MenuItemResponse updateMenuItem(
            @PathVariable UUID id,
            @PathVariable UUID itemId,
            @Valid @RequestBody MenuItemRequest request,
            Authentication authentication) {
        return restaurantService.updateMenuItem(
                id, itemId, request, authentication);
    }
}
