package com.dineflex.dineflex.service;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.repository.RestaurantRepository;
import com.dineflex.dineflex.security.CurrentStaff;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;


import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

@Service
public class Tenants {
    private final RestaurantRepository restaurants;
    private final CurrentStaff staff;
    private final MongoTemplate mongo;

    public Tenants(RestaurantRepository restaurants, CurrentStaff staff, MongoTemplate mongo) {
        this.restaurants = restaurants;
        this.staff = staff;
        this.mongo = mongo;
    }

    public Restaurant queueStaff(Role... roles) {
        var account = staff.require(roles);
        if (account.restricted().contains("QUEUE")) throw Problem.denied();
        return requireActive(byId(account.restaurantId()));
    }

    public Restaurant publicRestaurant(String slug) {
        return requireActive(restaurants.findBySlug(slug).orElseThrow(Problem::missing));
    }

    private Restaurant byId(String id) {
        if (id == null) throw Problem.denied();
        return restaurants.findById(id).orElseThrow(Problem::missing);
    }

    private Restaurant requireActive(Restaurant restaurant) {
        if (!restaurant.active()) throw Problem.denied();
        return restaurant;
    }

    public void lock(Restaurant restaurant) {
        long matched = mongo.updateFirst(query(where("_id").is(restaurant.id()).and("version").is(restaurant.version())),
                new Update().inc("operationSequence", 1).inc("version", 0), Restaurant.class).getMatchedCount();
        if (matched != 1) throw Problem.conflict("Restaurant settings changed. Refresh and retry.");
    }
}
