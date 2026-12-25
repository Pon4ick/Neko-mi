package eu.kanade.tachiyomi.network

import java.io.IOException

class HttpException(val code: Int) : IOException("HTTP $code")
