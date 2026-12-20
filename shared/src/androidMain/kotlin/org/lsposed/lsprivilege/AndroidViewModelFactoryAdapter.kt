package org.lsposed.lsprivilege

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import kotlin.reflect.KClass

/** Adapts Android lifecycle's Class-based factory entry point to the shared KClass implementation. */
internal class AndroidViewModelFactoryAdapter(
    private val delegate: AppViewModelFactory,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
        delegate.create(modelClass.kotlin, extras)

    override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
        delegate.create(modelClass, extras)
}
