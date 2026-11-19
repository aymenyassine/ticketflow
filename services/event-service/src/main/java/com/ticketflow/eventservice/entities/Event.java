package com.ticketflow.eventservice.entities;

import com.ticketflow.eventservice.dto.EventRequest;
import com.ticketflow.eventservice.exceptions.BusinessRuleException;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

@Entity
@Table(name = "simple_events")
public class Event {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(nullable = false) private String title;
    @Column(nullable = false, length = 2000) private String description;
    @Column(nullable = false) private String venue;
    @Column(nullable = false) private Instant startsAt;
    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal price;
    @Column(nullable = false) private int capacity;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private EventStatus status = EventStatus.DRAFT;
    @Column(nullable = false) private Instant createdAt = Instant.now();

    @Column(updatable = false)
    private String organizerSubject;

    @Version @Column(nullable = false, columnDefinition = "bigint default 0") private long version;
    private Instant modifiedAt;
    private Instant endsAt;
    private boolean catalogueEnabled;
    @ManyToOne(fetch = FetchType.LAZY) private Venue catalogueVenue;
    @ManyToOne(fetch = FetchType.LAZY) private Category category;
    @org.hibernate.annotations.BatchSize(size = 32)
    @org.hibernate.annotations.SQLRestriction("active = true")
    @OneToMany(mappedBy = "event", cascade = CascadeType.PERSIST)
    private List<TicketTier> tiers = new ArrayList<>();

    protected Event() {}
    public Event(String organizerSubject) { this.organizerSubject = organizerSubject; }

    public void edit(EventRequest request, Venue selectedVenue, Category selectedCategory) {
        if (status != EventStatus.DRAFT) throw new BusinessRuleException("Only a draft event can be updated");
        if (request.version() != null && request.version() != version)
            throw new BusinessRuleException("The draft was changed; reload it before saving");
        if (catalogueEnabled && !request.usesCatalogue())
            throw new BusinessRuleException("A catalogue draft requires its catalogue fields");
        catalogueEnabled = request.usesCatalogue();
        title = request.title().trim();
        description = request.description().trim();
        startsAt = request.startsAt();
        capacity = request.capacity();
        modifiedAt = Instant.now();
        if (!catalogueEnabled) {
            if (request.venue() == null || request.venue().isBlank() || request.price() == null)
                throw new BusinessRuleException("Venue and price are required for a single-price event");
            venue = request.venue().trim();
            price = request.price();
            return;
        }
        catalogueVenue = selectedVenue;
        category = selectedCategory;
        venue = selectedVenue == null ? "" : selectedVenue.getName();
        endsAt = request.endsAt();
        if (endsAt != null && !endsAt.isAfter(startsAt))
            throw new BusinessRuleException("Event end must follow its start");
        replaceTiers(request.tiers() == null ? List.of() : request.tiers());
        price = activeTiers().stream().map(TicketTier::getPrice).min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
    }

    private void replaceTiers(List<EventRequest.Tier> inputs) {
        var previous = new ArrayList<>(activeTiers());
        Set<String> names = new HashSet<>();
        for (var input : inputs) {
            if (!names.add(input.name().trim().toLowerCase(Locale.ROOT)))
                throw new BusinessRuleException("Tier names must be unique within the event");
            if (!previous.removeIf(tier -> tier.matches(input))) tiers.add(new TicketTier(this, input));
        }
        previous.forEach(TicketTier::retire);
    }

    public List<TicketTier> activeTiers() {
        return tiers.stream().filter(TicketTier::isActive).sorted(Comparator.comparing(TicketTier::getName)).toList();
    }
    public long getVersion() { return version; }
    public Instant getEndsAt() { return endsAt; }
    public Venue getCatalogueVenue() { return catalogueVenue; }
    public Category getCategory() { return category; }

    public void publish() {
        if (status != EventStatus.DRAFT) throw new BusinessRuleException("Event must be DRAFT");
        if (!startsAt.isAfter(Instant.now())) throw new BusinessRuleException("Event start must be in the future");
        if (catalogueEnabled) {
            List<TicketTier> configured = activeTiers();
            if (catalogueVenue == null || category == null || endsAt == null || configured.isEmpty())
                throw new BusinessRuleException("Publication requires a venue, category, end date and ticket tiers");
            if (configured.stream().mapToLong(TicketTier::getCapacity).sum() > capacity)
                throw new BusinessRuleException("Tier capacities exceed the event capacity");
            if (configured.stream().anyMatch(t -> t.getSalesEnd().isAfter(startsAt)))
                throw new BusinessRuleException("Ticket sales must end by the event start");
        }
        status = EventStatus.PUBLISHED;
    }
    public void close() {
        if (status != EventStatus.PUBLISHED) throw new BusinessRuleException("Event must be PUBLISHED");
        status = EventStatus.CLOSED;
    }
    public UUID getId() { return id; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public String getVenue() { return venue; }
    public Instant getStartsAt() { return startsAt; }
    public BigDecimal getPrice() { return price; }
    public int getCapacity() { return capacity; }
    public EventStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
