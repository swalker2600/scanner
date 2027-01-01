package io.github.swalker2600.scanner;

/**
 * A line of the list.
 * @param kind only for headings: what a tap opens
 * @param old not heard at the last look
 */
record Row(String title, String detail, String right, String kind, boolean old) {}
