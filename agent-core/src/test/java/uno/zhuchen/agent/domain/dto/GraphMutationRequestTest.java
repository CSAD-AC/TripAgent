package uno.zhuchen.agent.domain.dto;

import org.junit.jupiter.api.Test;
import uno.zhuchen.workflow.run.model.GraphMutation;
import uno.zhuchen.workflow.run.model.GraphMutationType;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GraphMutationRequestTest {

    @Test
    void convertsValidBudgetAndPreferenceMutation() {
        GraphMutationRequest request = new GraphMutationRequest();
        request.setType("UPDATE_CONSTRAINT");
        request.setChanges(Map.of("budget", 4000, "preferences", List.of("文化", "美食")));
        request.setReason("降低预算");

        GraphMutation mutation = request.toMutation();

        assertEquals(GraphMutationType.UPDATE_CONSTRAINT, mutation.getType());
        assertEquals(4000, mutation.getChanges().get("budget"));
        assertEquals(List.of("文化", "美食"), mutation.getChanges().get("preferences"));
    }

    @Test
    void rejectsNonPositiveNumber() {
        GraphMutationRequest request = new GraphMutationRequest();
        request.setType("UPDATE_CONSTRAINT");
        request.setChanges(Map.of("budget", 0));

        assertThrows(IllegalArgumentException.class, request::toMutation);
    }

    @Test
    void rejectsUnknownConstraintField() {
        GraphMutationRequest request = new GraphMutationRequest();
        request.setType("UPDATE_CONSTRAINT");
        request.setChanges(Map.of("password", "hidden"));

        assertThrows(IllegalArgumentException.class, request::toMutation);
    }

    @Test
    void lockRequiresTargetEntityId() {
        GraphMutationRequest request = new GraphMutationRequest();
        request.setType("LOCK_ENTITY");

        assertThrows(IllegalArgumentException.class, request::toMutation);
    }

    @Test
    void missingTypeIsRejected() {
        assertThrows(IllegalArgumentException.class, new GraphMutationRequest()::toMutation);
    }
}
