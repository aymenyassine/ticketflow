package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.Customer;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerRepo extends JpaRepository<Customer, Long> {

    Optional<Customer> findByKeycloakSubject(String subject);

    // Serialize updates and closure of the same profile inside the service transaction.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Customer c where c.id = :id")
    Optional<Customer> findByIdForUpdate(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Customer c where c.keycloakSubject = :subject")
    Optional<Customer> findBySubjectForUpdate(String subject);

    boolean existsByKeycloakSubject(String subject);

    boolean existsByEmail(String email);
}
