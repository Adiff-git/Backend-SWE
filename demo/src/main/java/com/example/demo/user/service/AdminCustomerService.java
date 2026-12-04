package com.example.demo.user.service;

import com.example.demo.auth.service.AuthSessionService;
import com.example.demo.user.exception.AdminCustomerException;
import com.example.demo.user.exception.ResourceNotFoundException;
import com.example.demo.user.dto.request.AdminCustomerFilter;
import com.example.demo.user.dto.request.CustomerReactivation;
import com.example.demo.user.dto.request.CustomerSuspension;
import com.example.demo.user.entity.User;
import com.example.demo.user.dto.response.AdminCustomerResponse.Detail;
import com.example.demo.user.dto.response.AdminCustomerResponse.Page;
import com.example.demo.user.enums.AccountStatus;
import com.example.demo.user.repository.AdminCustomerQueries;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminCustomerService {
    private final UserService users;
    private final AdminCustomerQueries queries;
    private final AuthSessionService sessions;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(AdminCustomerFilter filter) {
        return queries.list(filter);
    }

    public Detail detail(long id) {
        return queries.detail(id).orElseThrow(ResourceNotFoundException::new);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void suspend(long actor, long id, CustomerSuspension command) {
        User customer = lockCustomer(actor, id);
        if (customer.getAccountStatus() == AccountStatus.SUSPENDED) return;
        if (customer.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new AdminCustomerException(409, "Customer account cannot be suspended in its current state");
        }

        var at = clock.instant().truncatedTo(ChronoUnit.MICROS);
        customer.setAccountStatus(AccountStatus.SUSPENDED);
        sessions.revokeForAccountSuspension(id, at);
        queries.recordSuspension(actor, id, at, command);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reactivate(long actor, long id, CustomerReactivation command) {
        User customer = lockCustomer(actor, id);
        if (customer.getAccountStatus() != AccountStatus.SUSPENDED) {
            throw new AdminCustomerException(409, "Only suspended customers can be reactivated");
        }
        if (queries.reactivationCaseUsed(id, command.verificationCaseReference())) {
            throw new AdminCustomerException(409, "Verification case reference was already used for this customer");
        }

        var at = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // Legacy suspensions may predate session revocation. Existing revocation timestamps are preserved.
        sessions.revokeForAccountSuspension(id, at);
        customer.setAccountStatus(AccountStatus.ACTIVE);
        queries.recordReactivation(actor, id, at, command.verificationCaseReference());
    }

    /** Must participate in the issuing transaction to serialize with account suspension. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockActiveCustomer(long id) {
        User customer = users.getUserEntityForUpdate(id);
        if (!queries.isCustomer(id)) throw new ResourceNotFoundException();
        if (customer.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new AdminCustomerException(409, "Customer account is not active");
        }
    }

    private User lockCustomer(long actor, long id) {
        if (actor == id) throw new ResourceNotFoundException();
        User customer = users.getUserEntityForUpdate(id);
        if (!queries.isCustomer(id)) throw new ResourceNotFoundException();
        return customer;
    }
}
