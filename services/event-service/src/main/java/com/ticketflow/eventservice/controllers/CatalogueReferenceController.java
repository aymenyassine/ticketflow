package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.entities.Category;
import com.ticketflow.eventservice.entities.Venue;
import com.ticketflow.eventservice.repos.CategoryRepo;
import com.ticketflow.eventservice.repos.VenueRepo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/events")
public class CatalogueReferenceController {
    private final VenueRepo venues;
    private final CategoryRepo categories;

    public CatalogueReferenceController(VenueRepo venues, CategoryRepo categories) {
        this.venues = venues;
        this.categories = categories;
    }

    public record VenueInput(@NotBlank @Size(max = 255) String name, @NotBlank @Size(max = 255) String city, @Size(max = 255) String address) {}
    public record CategoryInput(@NotBlank @Size(max = 255) String name) {}
    public record VenueView(UUID id, String name, String city, String address) {
        static VenueView from(Venue venue) { return new VenueView(venue.getId(), venue.getName(), venue.getCity(), venue.getAddress()); }
    }
    public record CategoryView(UUID id, String name) {
        static CategoryView from(Category category) { return new CategoryView(category.getId(), category.getName()); }
    }

    @GetMapping("/venues")
    public List<VenueView> venues() {
        return venues.findAll(Sort.by("name")).stream().map(VenueView::from).toList();
    }
    @PostMapping("/venues") @ResponseStatus(HttpStatus.CREATED)
    public VenueView createVenue(@Valid @RequestBody VenueInput input) {
        return VenueView.from(venues.save(new Venue(input.name(), input.city(), input.address())));
    }
    @GetMapping("/categories")
    public List<CategoryView> categories() {
        return categories.findAll(Sort.by("name")).stream().map(CategoryView::from).toList();
    }
    @PostMapping("/categories") @ResponseStatus(HttpStatus.CREATED)
    public CategoryView createCategory(@Valid @RequestBody CategoryInput input) {
        return CategoryView.from(categories.save(new Category(input.name())));
    }
}
