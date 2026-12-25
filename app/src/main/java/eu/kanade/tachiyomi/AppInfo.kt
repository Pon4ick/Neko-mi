package eu.kanade.tachiyomi

import eu.kanade.tachiyomi.source.model.SManga.ContentRating
import eu.kanade.tachiyomi.util.system.ImageUtil
import org.nekomanga.BuildConfig
import org.nekomanga.constants.MdConstants
import org.nekomanga.domain.site.MangaDexPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object AppInfo {
    fun getVersionCode(): Int = BuildConfig.VERSION_CODE

    fun getVersionName(): String = BuildConfig.VERSION_NAME

    fun getSupportedImageMimeTypes(): List<String> = ImageUtil.ImageType.entries.map { it.mime }

    fun getMaxContentRating(): ContentRating {
        val visible = Injekt.get<MangaDexPreferences>().visibleContentRatings().get()
        return when {
            MdConstants.ContentRating.pornographic in visible -> ContentRating.Adults
            MdConstants.ContentRating.erotica in visible -> ContentRating.Mature
            MdConstants.ContentRating.suggestive in visible -> ContentRating.Teen
            else -> ContentRating.Everyone
        }
    }
}
