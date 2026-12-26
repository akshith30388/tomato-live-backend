package com.tomato.live.eval.service;

import com.tomato.live.auth.security.JwtService;
import com.tomato.live.common.enums.RiderAvailability;
import com.tomato.live.common.enums.Role;
import com.tomato.live.eval.dto.EvalActorsRequest;
import com.tomato.live.eval.dto.EvalActorsResponse;
import com.tomato.live.restaurant.entity.MenuItem;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.restaurant.repository.MenuItemRepository;
import com.tomato.live.restaurant.repository.RestaurantRepository;
import com.tomato.live.rider.entity.Rider;
import com.tomato.live.rider.repository.RiderRepository;
import com.tomato.live.rider.service.RiderLocationStore;
import com.tomato.live.user.entity.User;
import com.tomato.live.user.repository.UserRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
public class EvalActorService {
    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final RiderLocationStore locationStore;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public EvalActorService(UserRepository userRepository,
                            RiderRepository riderRepository,
                            RestaurantRepository restaurantRepository,
                            MenuItemRepository menuItemRepository,
                            RiderLocationStore locationStore,
                            PasswordEncoder passwordEncoder,
                            JwtService jwtService) {
        this.userRepository = userRepository;
        this.riderRepository = riderRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.locationStore = locationStore;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public EvalActorsResponse createActors(EvalActorsRequest request) {
        String batch = UUID.randomUUID().toString().substring(0, 8);
        String passwordHash = passwordEncoder.encode("EvalPass-" + UUID.randomUUID());
        int capacity = request.rider_capacity() == null ? 2 : request.rider_capacity();
        BigDecimal lat = request.near().lat();
        BigDecimal lng = request.near().lng();
        Instant now = Instant.now();

        List<EvalActorsResponse.EvalRider> riders = new ArrayList<>();
        for (int i = 0; i < request.riders(); i++) {
            String email = "eval-rider-" + batch + "-" + i + "@tomato.local";
            User user = userRepository.save(
                    new User("Eval Rider " + i, email, passwordHash, Role.RIDER));
            Rider rider = new Rider(user, capacity);
            rider.setAvailability(RiderAvailability.ONLINE);
            rider.recordLocation(lat, lng);
            rider = riderRepository.save(rider);
            locationStore.recordLocation(rider.getId(), lat, lng);
            locationStore.setAvailability(rider.getId(), true);
            riders.add(new EvalActorsResponse.EvalRider(
                    rider.getId(),
                    user.getId(),
                    email,
                    jwtService.generateToken(user),
                    capacity,
                    lat,
                    lng));
        }

        List<EvalActorsResponse.EvalRestaurant> restaurants = new ArrayList<>();
        for (int i = 0; i < request.restaurants(); i++) {
            String email = "eval-restaurant-" + batch + "-" + i + "@tomato.local";
            User owner = userRepository.save(
                    new User("Eval Owner " + i, email, passwordHash, Role.RESTAURANT));
            Restaurant restaurant = new Restaurant(
                    "Eval Restaurant " + batch + "-" + i,
                    email,
                    "Evaluation Street " + i,
                    lat,
                    lng,
                    true);
            restaurant.setOwner(owner);
            restaurant = restaurantRepository.save(restaurant);
            MenuItem item = menuItemRepository.save(new MenuItem(
                    restaurant,
                    "Eval Dish " + i,
                    "Generated evaluation menu item",
                    new BigDecimal("250.00"),
                    true));
            restaurants.add(new EvalActorsResponse.EvalRestaurant(
                    restaurant.getId(),
                    owner.getId(),
                    email,
                    jwtService.generateToken(owner),
                    item.getId(),
                    item.getPrice()));
        }

        List<EvalActorsResponse.EvalCustomer> customers = new ArrayList<>();
        for (int i = 0; i < request.customers(); i++) {
            String email = "eval-customer-" + batch + "-" + i + "@tomato.local";
            User customer = userRepository.save(
                    new User("Eval Customer " + i, email, passwordHash, Role.CUSTOMER));
            customers.add(new EvalActorsResponse.EvalCustomer(
                    customer.getId(),
                    email,
                    jwtService.generateToken(customer)));
        }

        return new EvalActorsResponse(riders, restaurants, customers);
    }
}
