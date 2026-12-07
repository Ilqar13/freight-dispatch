package az.freight.autopilot;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/** Avtopilotu fonda dərhal işə salır (ayrı bean: @Async öz sinfinin içindən çağırılanda işləmir). */
@Component
public class AutopilotKick {

    private final ObjectProvider<AutopilotRunner> runner;

    public AutopilotKick(ObjectProvider<AutopilotRunner> runner) {
        this.runner = runner;
    }

    @Async
    public void later() {
        try {
            Thread.sleep(500);   // çağıran tranzaksiya commit olsun
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        runner.getObject().runAll();
    }
}
