package dev.ysntrkc.focusflow.wordcount;

public record WordCountChange(int latest, int baseline, int delta, boolean fromFirst) {}
