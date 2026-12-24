package com.gtnhflow.platform.perception.adapter;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class Gt5uMachineIdentityTest {

    @Test
    void sameHostDistinguishesModelAndInstanceEvenForEqualObjects() {
        Gt5uPerceptionAdapter.MachineIdentities ids = new Gt5uPerceptionAdapter.MachineIdentities();
        Object machine = new String("same");
        long first = ids.token(42, machine);
        Assertions.assertNotEquals(first, ids.token(43, machine));
        Assertions.assertNotEquals(first, ids.token(42, new String("same")));
        Assertions.assertNotEquals(first, ids.token(42, null));
        Assertions.assertEquals(first, ids.token(42, machine));
    }
}
