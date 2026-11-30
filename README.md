# Smart Energy Brain

An intelligent residential electricity management system built in **Java** with zero external runtime dependencies. Smart Energy Brain combines a physics-inspired Home Microgrid Digital Twin, online machine learning load/solar forecasting, Dynamic Programming Model Predictive Control (MPC) optimization, statistical anomaly diagnostics, an explainable AI Energy Advisor, and an embedded real-time Web Dashboard.

## Key Capabilities

- **Online Hybrid Load & Solar Forecaster (`DemandForecaster`)**: Combines a 24-hour diurnal exponential-smoothing baseline with an online SGD-trained harmonic & thermal linear regression model (`sin/cos` time-of-day harmonics + heating/cooling degree features) and weather-adjusted PV irradiance curves.
- **24-Hour MPC Battery & Load Optimizer (`EnergyOptimizer`)**: Solves a 24-hour Dynamic Programming optimization problem over discretized battery State-of-Charge (SoC) bins to minimize Time-of-Use (TOU) cost, carbon intensity, and battery wear while preserving the configured reserve floor. Also schedules deferrable loads (EV charger, smart water heater, washer/dryer) into lowest marginal-cost solar/off-peak windows.
- **Statistical Anomaly Diagnostics (`AnomalyDetector`)**: Uses Welford's online running mean/variance per hour-of-day bucket alongside domain rules to detect abnormal load spikes, overnight phantom/vampire loads, solar array derating, and high peak-tariff exposure.
- **Explainable AI Energy Advisor (`EnergyAdvisorAgent`)**: Grounded natural-language Q&A engine that answers questions about bills, EV charging windows, battery strategy, top energy consumers, solar forecasts, and active anomalies using live telemetry.
- **Home Microgrid Digital Twin (`HomeDigitalTwin`)**: Simulates rooftop solar PV, indoor thermal inertia, HVAC duty cycles, controllable/deferrable appliances, battery energy balance, and utility grid import/export.
- **Embedded REST API & Live Web Dashboard (`ApiServer` + `src/main/resources/web/`)**: Virtual-thread `HttpServer` serving both the REST API and an interactive real-time dashboard (power flow, 24h forecast & SoC chart, appliance controls, AI recommendations, autopilot toggle, and advisor chat).

## Project Structure

```text
smart-energy-brain/
├── build.sh                                         # Compile, test, package, and run script
├── pom.xml                                          # Standard Maven project descriptor
└── src/
    ├── main/
    │   ├── java/com/smartenergybrain/
    │   │   ├── App.java                             # Application entrypoint & background ticker
    │   │   ├── ai/
    │   │   │   ├── AnomalyDetector.java             # Welford Z-score & circuit anomaly detector
    │   │   │   ├── DemandForecaster.java            # Online diurnal + SGD regression forecaster
    │   │   │   ├── EnergyAdvisorAgent.java          # Grounded AI Q&A advisor
    │   │   │   └── EnergyOptimizer.java             # 24h Dynamic Programming MPC optimizer
    │   │   ├── api/
    │   │   │   └── ApiServer.java                   # JDK HttpServer REST API + static UI host
    │   │   ├── core/
    │   │   │   ├── EventBus.java                    # Virtual-thread async event bus
    │   │   │   ├── JsonCodec.java                   # Zero-dependency JSON parser/serializer
    │   │   │   └── SmartEnergyBrainService.java     # Central brain & autopilot orchestrator
    │   │   ├── domain/                              # Immutable records & sealed ControlAction
    │   │   ├── simulation/
    │   │   │   └── HomeDigitalTwin.java             # Home microgrid physics simulator
    │   │   └── storage/
    │   │       └── TelemetryStore.java              # Bounded thread-safe ring buffer
    │   └── resources/web/
    │       ├── index.html                           # Live Energy OS dashboard
    │       ├── styles.css
    │       └── app.js
    └── test/java/com/smartenergybrain/                # Automated unit & HTTP integration tests
```

## Quick Start

```bash
cd smart-energy-brain
chmod +x build.sh

# Compile, run all unit & integration tests, and package runnable JAR
./build.sh all

# Run the application (starts on http://127.0.0.1:8085/)
./build.sh run
# or run the packaged JAR directly:
java -jar target/smart-energy-brain.jar --port 8085
```

## REST API Endpoints

- `GET /api/health` — Service health & tick status
- `GET /api/state` — Full digital twin state, appliances, battery, tariff, KPIs, recommendations, anomalies
- `GET /api/history?count=48` — Recent telemetry snapshots
- `GET /api/forecast` — 24h load/solar forecast + MPC optimal schedule
- `POST /api/appliances/{id}/control` — Set appliance state (`ON`, `ECO`, `OFF`, `SCHEDULED`, `SHED`)
- `POST /api/battery/mode` — Set battery dispatch mode (`SELF_CONSUME`, `CHARGE_FROM_GRID`, `DISCHARGE_TO_HOME`, `HOLD`)
- `POST /api/recommendations/{id}/apply` — Apply an AI recommendation
- `POST /api/simulation/fast-forward` — Fast-forward simulation (`{"hours": 6, "stepMinutes": 60}`)
- `POST /api/simulation/config` — Configure weather, critical peak event, autopilot, or live ticking
- `POST /api/simulation/demo-spike` — Inject a peak load spike to test anomaly detection
- `POST /api/advisor/ask` — Query the AI Energy Advisor (`{"question": "..."}`)
# smart-energy-brain
