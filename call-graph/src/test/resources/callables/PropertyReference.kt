// A property reference names a declaration with no body, so the walk stops there as a leaf.

fun entryProperty(): Any = ::middleProperty

val middleProperty: () -> Unit = {}
