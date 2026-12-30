package com.downloadmaster.core.common

/**
 * Where a recorded file is after [old] became [new]. Returns [path] unchanged if it was not
 * affected, and null if it was deleted. Children of a document URI are separated by "%2F".
 */
fun relocatedPath(path: String, old: String, new: String?): String? = when {
    path == old -> new
    path.startsWith("$old/") || path.startsWith("$old%2F") -> new?.plus(path.substring(old.length))
    else -> path
}
