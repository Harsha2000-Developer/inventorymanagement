package com.ecommerce.inventorymanagement.controller;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ecommerce.inventorymanagement.exception.NotFoundException;
import com.ecommerce.inventorymanagement.model.Reservation;
import com.ecommerce.inventorymanagement.model.StockItem;
import com.ecommerce.inventorymanagement.security.SecurityConfig;
import com.ecommerce.inventorymanagement.security.SecurityErrorHandler;
import com.ecommerce.inventorymanagement.service.ReservationService;
import com.ecommerce.inventorymanagement.service.StockService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(InventoryController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class})
class InventoryControllerTest {

    private static final UUID PRODUCT = UUID.randomUUID();

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private StockService stockService;
    @MockitoBean
    private ReservationService reservationService;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void anySignedInUserCanReadStock() throws Exception {
        StockItem item = new StockItem(PRODUCT);
        item.setAvailable(4);
        when(stockService.getStock(PRODUCT)).thenReturn(item);

        mvc.perform(get("/api/v1/inventory/" + PRODUCT).with(customer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(4))
                .andExpect(jsonPath("$.reserved").value(0));
        mvc.perform(get("/api/v1/inventory/" + PRODUCT)).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownProductIs404() throws Exception {
        when(stockService.getStock(PRODUCT)).thenThrow(new NotFoundException("PRODUCT_NOT_FOUND", "Product not found"));

        mvc.perform(get("/api/v1/inventory/" + PRODUCT).with(customer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    void onlyAdminsSetStockAndValuesAreValidated() throws Exception {
        StockItem item = new StockItem(PRODUCT);
        item.setAvailable(10);
        when(stockService.setAvailableStock(PRODUCT, 10)).thenReturn(item);

        mvc.perform(put("/api/v1/inventory/" + PRODUCT).with(customer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"available\":10}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/inventory/" + PRODUCT).with(admin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"available\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(10));
        mvc.perform(put("/api/v1/inventory/" + PRODUCT).with(admin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"available\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.violations[0].field").value("available"));
        mvc.perform(put("/api/v1/inventory/" + PRODUCT).with(admin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"available\":1.5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_BODY"));
    }

    @Test
    void reservationsAreAdminOnly() throws Exception {
        UUID order = UUID.randomUUID();
        when(reservationService.getReservation(order)).thenReturn(Reservation.reserved(order, Map.of(PRODUCT, 2)));

        mvc.perform(get("/api/v1/inventory/reservations/" + order).with(customer()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/inventory/reservations/" + order).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESERVED"))
                .andExpect(jsonPath("$.items['" + PRODUCT + "']").value(2));
    }

    private static RequestPostProcessor customer() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private static RequestPostProcessor admin() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }
}
