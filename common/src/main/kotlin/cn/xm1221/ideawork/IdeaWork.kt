package cn.xm1221.ideawork

import cn.xm1221.ideawork.platform.IdeaWorkExpectPlatform
import cn.xm1221.ideawork.protocol.IdeaWorkNetwork
import org.apache.logging.log4j.LogManager

/**
 * Loader-independent entry point for IdeaWork.
 *
 * This object deliberately contains only infrastructure that exists in M0. Feature APIs are added
 * with their real implementations rather than as placeholders.
 */
object IdeaWork {
    const val MOD_ID: String = "ideawork"

    private val logger = LogManager.getLogger(MOD_ID)
    private val initializationLock = Any()

    @Volatile
    private var initialized = false

    @JvmStatic
    fun initialize() {
        synchronized(initializationLock) {
            if (initialized) {
                return
            }

            val loader = IdeaWorkExpectPlatform.platformName()
            val version = IdeaWorkExpectPlatform.modVersion()
            logger.info("IdeaWork {} is initializing on {}", version, loader)
            IdeaWorkNetwork.initialize()
            initialized = true
            logger.info("IdeaWork {} initialized on {}", version, loader)
        }
    }

    @JvmStatic
    fun isInitialized(): Boolean = initialized

    @JvmStatic
    fun loaderName(): String = IdeaWorkExpectPlatform.platformName()

    @JvmStatic
    fun version(): String = IdeaWorkExpectPlatform.modVersion()
}
