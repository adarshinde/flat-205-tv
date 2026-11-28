package com.adarsh.f1hub;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

import java.util.List;

/**
 * Base of the read-only feeds behind the launcher's Home tiles. A subclass names its columns and returns its rows
 * (from one or more TileCaches, which never block after the first fetch); everything else is refused.
 */
abstract class TileProvider extends ContentProvider {
    abstract String[] columns();

    abstract List<Object[]> rows();

    @Override public final Cursor query(Uri u, String[] projection, String selection, String[] args, String order) {
        MatrixCursor c = new MatrixCursor(columns());
        for (Object[] r : rows()) c.addRow(r);
        return c;
    }

    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
