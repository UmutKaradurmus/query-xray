package dev.karadurmus.queryxray.lab;

public class LabBusyException extends RuntimeException {

    public LabBusyException() {
        super("Another query is being analysed. Try again in a moment.");
    }
}
