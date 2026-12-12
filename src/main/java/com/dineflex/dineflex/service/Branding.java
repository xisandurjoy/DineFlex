package com.dineflex.dineflex.service;

import com.dineflex.dineflex.model.RestaurantLogo;
import com.dineflex.dineflex.repository.TenantData;
import org.springframework.stereotype.Service;

@Service
public class Branding {
    private final TenantData data;
    private final Tenants tenants;

    public Branding(TenantData data, Tenants tenants) {
        this.data = data;
        this.tenants = tenants;
    }

    public boolean hasLogo(String tenant) {
        return data.exists(tenant, null, RestaurantLogo.class);
    }

    public byte[] logo(String slug) {
        var restaurant = tenants.publicRestaurant(slug);
        return data.get(restaurant.id(), restaurant.id(), RestaurantLogo.class).png();
    }
}
