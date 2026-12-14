package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.accounting.ReservationFactory;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Task 2.1: a reservation is created from the owner-entered {@code --budget <CUR>:<amount>} without rounding. */
class ReservationFactoryTest {

    @TempDir
    Path workspace;

    @Test
    void createsReservationFromPackedBudgetAndRejectsInexactInput() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        ReservationFactory factory = new ReservationFactory();

        LedgerFixture.run(TestMemory.STORAGE, workspace,
                ledger -> factory.create(ledger, "res-1", scope, "USD:0.1000000"));

        BudgetReservationView view = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.balances("res-1")).orElseThrow();
        assertThat(view.budget().text()).isEqualTo("0.100000");
        assertThat(view.available().text()).isEqualTo("0.100000");
        assertThatThrownBy(() -> factory.parseBudget("USD:0.0000001"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("never rounded");
        assertThatThrownBy(() -> factory.parseBudget("USD:-0.010000"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> factory.parseBudget("USD"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
