package com.tk.auth.internal

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.posix.memcpy

/**
 * Keeps values in the Keychain, readable after the first unlock and never copied to another device.
 * Keychain items survive an uninstall, so the first use after an install removes the old ones.
 */
@OptIn(ExperimentalForeignApi::class)
internal class KeychainStorage(private val service: String) : SecureStorage {
    private val mutex = Mutex()
    private var installChecked = false

    /** Throws while the iPhone is locked and hasn't been unlocked since it started. */
    override suspend fun read(key: String): String? = locked {
        memScoped {
            val result = alloc<CFTypeRefVar>()
            val status = cf {
                SecItemCopyMatching(
                    item(key, kSecReturnData to kCFBooleanTrue, kSecMatchLimit to kSecMatchLimitOne),
                    result.ptr,
                )
            }
            when (status) {
                errSecSuccess -> (CFBridgingRelease(result.value) as? NSData)?.toByteArray()?.decodeToString()
                errSecItemNotFound -> null
                else -> throw KeychainException("read", status)
            }
        }
    }

    override suspend fun write(key: String, value: String?): Unit = locked {
        if (value == null) {
            delete(key)
            return@locked
        }
        cf {
            val data = retain(value.encodeToByteArray().toNSData())
            val attributes = dictionary(kSecValueData to data, kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
            when (val status = SecItemUpdate(item(key), attributes)) {
                errSecSuccess -> Unit
                errSecItemNotFound -> {
                    val added = SecItemAdd(
                        item(key, kSecValueData to data, kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly),
                        null,
                    )
                    if (added != errSecSuccess) throw KeychainException("add", added)
                }
                else -> throw KeychainException("update", status)
            }
        }
    }

    private fun delete(key: String?) {
        val status = cf { SecItemDelete(item(key)) } // a null key removes every item of this service
        if (status != errSecSuccess && status != errSecItemNotFound) throw KeychainException("delete", status)
    }

    /** One call at a time, off the main thread, and only after the old items of a previous install are gone. */
    private suspend fun <T> locked(block: () -> T): T = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!installChecked) {
                val defaults = NSUserDefaults.standardUserDefaults
                val marker = "$service.installed" // NSUserDefaults are removed with the app; the Keychain is not
                if (!defaults.boolForKey(marker)) {
                    delete(null)
                    defaults.setBool(true, forKey = marker)
                }
                installChecked = true
            }
            block()
        }
    }

    /** A query for one value of this service, or for all of them when [key] is null. */
    private fun CfScope.item(key: String?, vararg extra: Pair<CFStringRef?, CFTypeRef?>): CFDictionaryRef? =
        dictionary(
            kSecClass to kSecClassGenericPassword,
            kSecAttrService to retain(service),
            *listOfNotNull(key?.let { kSecAttrAccount to retain(it) }).toTypedArray(),
            *extra,
        )
}

internal class KeychainException(action: String, status: Int) : Exception("Keychain $action failed: $status")

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val result = ByteArray(length.toInt())
    if (result.isNotEmpty()) result.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return result
}

/** Releases the Core Foundation objects made in [block] when it ends. */
@OptIn(ExperimentalForeignApi::class)
private inline fun <T> cf(block: CfScope.() -> T): T {
    val scope = CfScope()
    try {
        return scope.block()
    } finally {
        scope.releaseAll()
    }
}

@OptIn(ExperimentalForeignApi::class)
private class CfScope {
    private val owned = mutableListOf<CFTypeRef>()

    fun retain(value: Any?): CFTypeRef? = CFBridgingRetain(value)?.also { owned += it }

    fun dictionary(vararg pairs: Pair<CFStringRef?, CFTypeRef?>): CFDictionaryRef? {
        val dictionary = CFDictionaryCreateMutable(
            null,
            pairs.size.convert(),
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        )
        pairs.forEach { [key, value] -> CFDictionaryAddValue(dictionary, key, value) }
        dictionary?.let { owned += it }
        return dictionary
    }

    fun releaseAll() = owned.forEach { CFRelease(it) }
}