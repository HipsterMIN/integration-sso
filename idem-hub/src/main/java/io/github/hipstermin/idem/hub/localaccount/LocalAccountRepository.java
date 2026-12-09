package io.github.hipstermin.idem.hub.localaccount;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LocalAccountRepository extends JpaRepository<LocalAccountEntity, String> {

    Optional<LocalAccountEntity> findByUsername(String username);

    List<LocalAccountEntity> findAllByOrderByUsernameAsc();
}
