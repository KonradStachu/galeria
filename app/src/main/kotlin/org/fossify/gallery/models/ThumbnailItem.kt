package org.fossify.gallery.models

open class ThumbnailItem

/** Subfolders shown above the photos of the opened folder. */
data class ThumbnailFolders(val directories: List<Directory>, val isExpanded: Boolean) : ThumbnailItem()
