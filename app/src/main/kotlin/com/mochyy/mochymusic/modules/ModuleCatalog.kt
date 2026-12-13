// the modules people can find from the modules page; tunova lists none (the list used to be read from mochy's repo)

package com.mochyy.mochymusic.modules

import com.mochyy.mochymusic.module.ModuleFeature
import javax.inject.Inject
import javax.inject.Singleton

data class CatalogModule(
    val name: String,
    val description: String,
    /** the module's link, what "add" checks and installs */
    val url: String,
    val adds: Set<ModuleFeature>,
    val author: String?,
    /** a link to its icon, shown on its row before it's added */
    val icon: String? = null,
)

@Singleton
class ModuleCatalog @Inject constructor() {
    /** always empty: nothing is downloaded, and adding a module from a link or a file still works */
    suspend fun load(): Result<List<CatalogModule>> = Result.success(emptyList())
}
