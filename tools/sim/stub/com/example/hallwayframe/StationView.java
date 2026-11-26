package com.example.hallwayframe;
/** Test stand-in: only what Town needs from the real view. */
public class StationView {
    static final String[] STOP_OF_ROW = {"", "", "30004", "30001", "30002", "30003", "30003"};
    static final class Veh { int row; String trip, route; double when; long target, seen; Town.Car car; boolean sent, pax, riders, gone; }
}
