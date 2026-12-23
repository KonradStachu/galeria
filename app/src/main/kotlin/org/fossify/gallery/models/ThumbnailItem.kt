package org.fossify.gallery.models

open class ThumbnailItem

/** A subfolder shown above the photos of the opened folder. */
data class ThumbnailFolder(val directory: Directory) : ThumbnailItem()
