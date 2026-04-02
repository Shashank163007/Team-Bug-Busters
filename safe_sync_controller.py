import asyncio
from collections import Counter, deque
from enum import Enum
from typing import TypedDict


class SystemState(Enum):
    STATE_STABLE = "Green"
    STATE_INTENT = "Yellow"
    STATE_BLOCK = "Red"
    STATE_EMERGENCY = "Flashing Red + Haptic"


class InputVector(TypedDict):
    lane_width_px: float
    vehicle_centroid_x: float
    target_lane_delta_v: float
    blind_spot_trigger: bool
    turn_signal_active: bool
    target_distance: float


class SafeSyncController:
    """
    Class-based Controller for the 'Safe-Sync' lane departure / collision warning system,
    implemented with Asynchronous Listeners to ensure UI stays responsive at 60fps.
    """

    def __init__(self, hysteresis_frames: int = 5):
        self.hysteresis_frames = hysteresis_frames
        self.state_buffer: deque[SystemState] = deque(
            maxlen=self.hysteresis_frames
        )
        self.current_state = SystemState.STATE_STABLE

    @staticmethod
    def calculate_ttc(distance: float, delta_v: float) -> float:
        """
        Calculate Time-to-Collision (TTC) using distance to object and relative velocity.
        """
        if delta_v <= 0:
            return float("inf")
        return distance / delta_v

    async def process_frame(self, input_vector: InputVector) -> SystemState:
        """
        Main logic execution per frame (called at 60fps).
        """
        # --- 1. Departure Logic ---
        # Centroid should ideally be 0. lane_width_px / 2 is the boundary from center.
        half_lane = input_vector["lane_width_px"] / 2.0
        # Prevent division by zero
        half_lane = max(half_lane, 1.0)

        lane_offset_ratio = abs(input_vector["vehicle_centroid_x"]) / half_lane

        system_alert = False
        if lane_offset_ratio > 0.75 and not input_vector.get(
            "turn_signal_active", False
        ):
            # SYSTEM_ALERT: LANE_DEPARTURE
            system_alert = True

        # --- 2. Gap Analysis (TTC) ---
        target_distance = input_vector.get("target_distance", float("inf"))
        delta_v = input_vector.get("target_lane_delta_v", 0.0)
        ttc = self.calculate_ttc(target_distance, delta_v)

        lane_insecure = False
        if ttc < 3.5 or input_vector.get("blind_spot_trigger", False):
            # Flag the lane as INSECURE
            lane_insecure = True

        # --- Base State Selection ---
        raw_state = SystemState.STATE_STABLE

        if system_alert and lane_insecure:
            raw_state = SystemState.STATE_EMERGENCY
        elif lane_insecure and input_vector.get("turn_signal_active", False):
            raw_state = SystemState.STATE_BLOCK
        elif system_alert:
            raw_state = SystemState.STATE_INTENT
        else:
            raw_state = SystemState.STATE_STABLE

        # --- 3. Hysteresis Buffer ---
        self.state_buffer.append(raw_state)

        # Apply smoothing: Find most frequent state in buffer to prevent flickering
        if len(self.state_buffer) > 0:
            counts = Counter(self.state_buffer)
            # Find the state with the highest count.
            # In a tie, prioritize the most severe state.
            severity = {
                SystemState.STATE_EMERGENCY: 4,
                SystemState.STATE_BLOCK: 3,
                SystemState.STATE_INTENT: 2,
                SystemState.STATE_STABLE: 1,
            }

            # max() gets the element with highest value based on priority tuple (count, severity)
            smoothed_state = max(
                counts.keys(), key=lambda s: (counts[s], severity[s])
            )
            self.current_state = smoothed_state
        else:
            self.current_state = raw_state

        # Yield to event loop to simulate non-blocking 60fps operation
        await asyncio.sleep(1 / 60.0)
        return self.current_state


async def stress_test():
    """
    Stress test simulating a car entering the blind spot at high speed, validating
    smooth states transitioning seamlessly during the pitch.
    """
    print("🚗 Starting Safe-Sync Stress Test Simulation...\n")

    controller = SafeSyncController(hysteresis_frames=5)

    # Define a sequence of inputs simulating a high-speed approach/drift scenario
    frames_data: list[InputVector] = [
        # Normal driving, centered, nothing near
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 0,
            "target_lane_delta_v": 0,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 100,
        },
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 0,
            "target_lane_delta_v": 0,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 100,
        },
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 0,
            "target_lane_delta_v": 0,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 100,
        },
        # Car drifts toward the lane line (> 0.75 ratio), crossing INTENT state
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 120,
            "target_lane_delta_v": 0,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 100,
        },
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 120,
            "target_lane_delta_v": 0,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 100,
        },
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 120,
            "target_lane_delta_v": 0,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 100,
        },
        # Car drifting AND high-speed car approaches in target lane (TTC < 3.5s).
        # Target is 30m away approaching at 10m/s -> TTC = 3.0s -> EMERGENCY STATE (Drifting + Insecure)
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 120,
            "target_lane_delta_v": 10,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 30,
        },
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 120,
            "target_lane_delta_v": 10,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 20,
        },
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 120,
            "target_lane_delta_v": 10,
            "blind_spot_trigger": False,
            "turn_signal_active": False,
            "target_distance": 10,
        },
        # Driver snaps back to center, turns on blinker, but car hits blind spot
        # (Intent to merge with turn signal, but lane insecure -> BLOCK STATE)
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 0,
            "target_lane_delta_v": 10,
            "blind_spot_trigger": True,
            "turn_signal_active": True,
            "target_distance": 0,
        },
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 0,
            "target_lane_delta_v": 10,
            "blind_spot_trigger": True,
            "turn_signal_active": True,
            "target_distance": 0,
        },
        {
            "lane_width_px": 300,
            "vehicle_centroid_x": 0,
            "target_lane_delta_v": 10,
            "blind_spot_trigger": True,
            "turn_signal_active": True,
            "target_distance": 0,
        },
    ]

    for frame_idx, frame in enumerate(frames_data, start=1):
        state = await controller.process_frame(frame)

        # Formatted output for demo purposes
        print(
            f"Frame {frame_idx:02d} | Ctr_X: {frame['vehicle_centroid_x']:>3} | "
            f"TTC: {SafeSyncController.calculate_ttc(frame['target_distance'], frame['target_lane_delta_v']):>4.1f}s | "
            f"BlindSp: {str(frame['blind_spot_trigger']):<5} | "
            f"Signal: {str(frame['turn_signal_active']):<5} || "
            f"UI State: {state.value} ({state.name})"
        )


if __name__ == "__main__":
    asyncio.run(stress_test())
