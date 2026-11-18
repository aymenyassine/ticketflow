package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.Customer;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerRepo extends JpaRepository<Customer, Long> {

    Optional<Customer> findByKeycloakSubject(String subject);

    @Modifying
    @Query("update Customer c set c.keycloakSubject = :subject where c.id = :id and c.keycloakSubject is null")
    int linkUnassigned(Long id, String subject);

    boolean existsByEmail(String email);
}
