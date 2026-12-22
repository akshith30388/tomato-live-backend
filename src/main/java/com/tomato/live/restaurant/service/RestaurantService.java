package com.tomato.live.restaurant.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.restaurant.dto.MenuItemRequest;
import com.tomato.live.restaurant.dto.MenuItemResponse;
import com.tomato.live.restaurant.dto.RestaurantRequest;
import com.tomato.live.restaurant.dto.RestaurantResponse;
import com.tomato.live.restaurant.entity.MenuItem;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.restaurant.repository.MenuItemRepository;
import com.tomato.live.restaurant.repository.RestaurantRepository;
import com.tomato.live.user.entity.User;
import com.tomato.live.user.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class RestaurantService {
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final UserRepository userRepository;

    public RestaurantService(RestaurantRepository restaurantRepository,
                             MenuItemRepository menuItemRepository,
                             UserRepository userRepository) {
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public RestaurantResponse create(RestaurantRequest request,
                                     Authentication authentication) {
        AuthenticatedUser principal = requireRestaurantUser(authentication);
        User owner = userRepository.findById(principal.getId())
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                        "Authenticated restaurant owner not found"));
        Restaurant restaurant = new Restaurant(
                request.name().trim(),
                request.email().trim().toLowerCase(),
                request.address().trim(),
                request.latitude(),
                request.longitude(),
                request.active() == null ? true : request.active()
        );
        restaurant.setOwner(owner);
        return toResponse(restaurantRepository.save(restaurant));
    }

    @Transactional(readOnly = true)
    public List<RestaurantResponse> findAll() {
        return restaurantRepository.findAll().stream()
                .filter(Restaurant::isActive)
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public RestaurantResponse findById(UUID restaurantId) {
        Restaurant restaurant = findRestaurant(restaurantId);
        if (!restaurant.isActive()) {
            throw new BusinessException(
                    HttpStatus.NOT_FOUND, "NOT_FOUND", "Restaurant not found");
        }
        return toResponse(restaurant);
    }

    @Transactional
    public RestaurantResponse update(UUID restaurantId,
                                     RestaurantRequest request,
                                     Authentication authentication) {
        Restaurant restaurant = findOwnedRestaurant(restaurantId, authentication);
        restaurant.update(
                request.name().trim(),
                request.email().trim().toLowerCase(),
                request.address().trim(),
                request.latitude(),
                request.longitude(),
                request.active()
        );
        return toResponse(restaurantRepository.save(restaurant));
    }

    @Transactional
    public MenuItemResponse addMenuItem(UUID restaurantId,
                                        MenuItemRequest request,
                                        Authentication authentication) {
        Restaurant restaurant = findOwnedRestaurant(restaurantId, authentication);
        MenuItem item = new MenuItem(
                restaurant,
                request.name().trim(),
                request.description(),
                request.price().setScale(2),
                request.available() == null ? true : request.available()
        );
        return toMenuResponse(menuItemRepository.save(item));
    }

    @Transactional(readOnly = true)
    public List<MenuItemResponse> getMenu(UUID restaurantId) {
        findRestaurant(restaurantId);
        return menuItemRepository.findByRestaurantId(restaurantId).stream()
                .filter(MenuItem::isAvailable)
                .map(this::toMenuResponse)
                .toList();
    }

    @Transactional
    public MenuItemResponse updateMenuItem(UUID restaurantId,
                                           UUID itemId,
                                           MenuItemRequest request,
                                           Authentication authentication) {
        findOwnedRestaurant(restaurantId, authentication);
        MenuItem item = menuItemRepository.findById(itemId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Menu item not found"));
        if (!item.getRestaurant().getId().equals(restaurantId)) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT",
                    "Menu item does not belong to restaurant");
        }
        item.update(
                request.name().trim(),
                request.description(),
                request.price().setScale(2),
                request.available()
        );
        return toMenuResponse(menuItemRepository.save(item));
    }

    private Restaurant findOwnedRestaurant(UUID restaurantId,
                                           Authentication authentication) {
        AuthenticatedUser principal = requireRestaurantUser(authentication);
        Restaurant restaurant = findRestaurant(restaurantId);
        if (principal.getRole() != Role.ADMIN
                && (restaurant.getOwner() == null
                || !restaurant.getOwner().getId().equals(principal.getId()))) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not own this restaurant");
        }
        return restaurant;
    }

    private AuthenticatedUser requireRestaurantUser(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof AuthenticatedUser principal)
                || (principal.getRole() != Role.RESTAURANT
                && principal.getRole() != Role.ADMIN)) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Restaurant role required");
        }
        return principal;
    }

    private Restaurant findRestaurant(UUID restaurantId) {
        return restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Restaurant not found"));
    }

    private RestaurantResponse toResponse(Restaurant restaurant) {
        return new RestaurantResponse(
                restaurant.getId(),
                restaurant.getName(),
                restaurant.getEmail(),
                restaurant.getAddress(),
                restaurant.getLatitude(),
                restaurant.getLongitude(),
                restaurant.isActive()
        );
    }

    private MenuItemResponse toMenuResponse(MenuItem item) {
        return new MenuItemResponse(
                item.getId(),
                item.getName(),
                item.getDescription(),
                item.getPrice(),
                item.isAvailable()
        );
    }
}
