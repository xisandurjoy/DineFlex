package com.dineflex.dineflex.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("restaurant_logos")
public record RestaurantLogo(@Id String id, String restaurantId, byte[] png) {}
