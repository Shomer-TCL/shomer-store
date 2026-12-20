package com.shomer.store.ui

internal sealed interface AppDetailLoad<out T> {
    data class Found<T>(val value: T) : AppDetailLoad<T>
    data object Missing : AppDetailLoad<Nothing>
    data object Failed : AppDetailLoad<Nothing>
}

internal fun <T : Any> classifyAppDetail(result: Result<T?>): AppDetailLoad<T> =
    result.fold(
        { value -> if (value == null) AppDetailLoad.Missing else AppDetailLoad.Found(value) },
        { AppDetailLoad.Failed },
    )
