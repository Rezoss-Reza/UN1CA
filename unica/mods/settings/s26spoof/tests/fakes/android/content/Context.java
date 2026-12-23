/* SPDX-License-Identifier: GPL-3.0-or-later */
package android.content;
public class Context {
    private final String name;
    public Context(String name) { this.name = name; }
    public ContentResolver getContentResolver() { return new ContentResolver(); }
    public String getPackageName() { return name; }
}
