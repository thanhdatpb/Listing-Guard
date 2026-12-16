package com.thanhdatpb.listingguard.trademark.catalog;

/** One known song reference: either its title alone, or a verbatim line from its lyrics. */
public record SongLyricEntry(String song, String artist, Kind kind, String source) {

    public SongLyricEntry(String song, String artist, Kind kind) {
        this(song, artist, kind, "");
    }

    public SongLyricEntry {
        source = source == null ? "" : source.strip();
    }

    public enum Kind {
        TITLE,
        LYRIC_LINE
    }
}
