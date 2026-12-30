package com.google.gson.annotations

/** Stands for the annotation of Douyin's Gson, which is known by its name. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FIELD)
annotation class SerializedName(val value: String, val alternate: Array<String> = [])
