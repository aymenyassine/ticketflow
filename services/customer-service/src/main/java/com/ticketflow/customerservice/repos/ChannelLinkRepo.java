package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.ChannelLink;
import com.ticketflow.customerservice.entities.NotificationChannel;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChannelLinkRepo extends JpaRepository<ChannelLink, Long> {
    Optional<ChannelLink> findByCustomerIdAndChannel(Long customerId, NotificationChannel channel);
    void deleteByCustomerId(Long customerId);
}
