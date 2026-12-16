import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.metrics.MetricsEngine;
import io.github.tah00r.breaknet.metrics.RequestOutcome;
import io.github.tah00r.breaknet.scenario.ScenarioLoader;
import io.github.tah00r.breaknet.scenario.ScenarioRunner;

import java.util.*;

public class Probe {
    static final ObjectMapper mapper = new ObjectMapper();

    static Map<String,Object> metrics() throws Exception {
        var engine = new MetricsEngine();
        for (int i = 0; i < 5000; i++)
            engine.begin("GET","/json").finish(200,RequestOutcome.FORWARDED);
        var samples = new ArrayList<Double>();
        var serialization = new ArrayList<Double>();
        for (int i = 0; i < 600; i++) {
            long t = System.nanoTime();
            var snapshot = engine.snapshot();
            long next = System.nanoTime();
            mapper.writeValueAsBytes(snapshot);
            if (i>=100) {
                samples.add((next-t)/1e6);
                serialization.add((System.nanoTime()-next)/1e6);
            }
        }
        Collections.sort(samples);
        Collections.sort(serialization);
        return Map.of("case","snapshot","n",samples.size(),"history",engine.snapshot().latencySamples(),
                "snapshotMedianMs",samples.get(249),"snapshotP95Ms",samples.get(474),
                "jsonMedianMs",serialization.get(249));
    }

    static Map<String,Object> scenario(int count) throws Exception {
        var loader = new ScenarioLoader();
        String yaml = "name: timing\nrepeat: true\nsteps:\n"
                + "  - duration: 5ms\n    latencyMs: 1\n  - duration: 5ms\n    latencyMs: 2\n".repeat(count/2);
        var scenario = loader.parse(yaml);
        var parse = new ArrayList<Double>();
        for (int i = 0; i < 10; i++) {
            long t = System.nanoTime();
            loader.parse(yaml);
            parse.add((System.nanoTime()-t)/1e6);
        }
        var store = new FaultConfigStore();
        var initial = store.snapshot();
        try (var runner = new ScenarioRunner(store)) {
            long start = System.nanoTime();
            runner.start(scenario);
            double startup = (System.nanoTime()-start)/1e6;
            var drift = new ArrayList<Double>();
            var cycles = new ArrayList<Double>();
            long last = 0;
            int missing = 0;
            while (last < count*2) {
                Thread.sleep(1);
                var status = runner.status();
                long index = status.completedCycles()*count + status.stepIndex();
                double elapsed = (System.nanoTime()-start)/1e6;
                if (elapsed>30000) throw new IllegalStateException("Scenario timeout");
                if (index == last) continue;
                if (index/count > last/count) cycles.add(elapsed-5*index);
                missing += (int)(index-last-1);
                drift.add(elapsed-5*index);
                last = index;
            }
            long t = System.nanoTime();
            runner.cancel();
            double cancel = (System.nanoTime()-t)/1e6;
            if (!store.snapshot().equals(initial)) throw new IllegalStateException("Baseline lost");
            return Map.of("case","scheduler","steps",count,"parseAndValidateMs",parse,
                    "startMs",startup,"cycleDriftMs",cycles,"missedTransitions",missing,
                    "cancelMs",cancel,"restored",true,"maxDriftMs",Collections.max(drift));
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println(mapper.writeValueAsString(args[0].equals("metrics") ?
                metrics() : scenario(Integer.parseInt(args[0]))));
    }
}
