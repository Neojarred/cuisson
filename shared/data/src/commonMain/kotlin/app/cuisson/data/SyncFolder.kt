package app.cuisson.data

/** What stopped a sync, as a fact. The app words it. */
enum class SyncProblem {
    /** What was typed cannot be an address. */
    BAD_ADDRESS,

    /** The name or the password was not accepted. */
    REFUSED,

    /** Signed in, and still not allowed to read or write here. */
    NOT_ALLOWED,

    /** Nothing is at this address. */
    NO_SUCH_FOLDER,

    /** Something answers, and it is not WebDAV. Usually the NAS's own web page. */
    NOT_WEBDAV,

    /** No room left. */
    FULL,

    /** The server has a limit on how large a file may be, and this one is over it. */
    TOO_LARGE,

    /** The server asked to be left alone for a while. */
    BUSY,

    /** The address now points somewhere else. */
    MOVED,

    /** On the internet and unencrypted, so the password was not sent. */
    EXPOSED,

    /** The server's certificate is not one this phone trusts. */
    UNTRUSTED,

    /** Something answers, and not in https. Often the port meant for http. */
    NO_HTTPS,

    /** No answer. Off, asleep, another network, or a permission: nothing here can tell which. */
    UNREACHABLE,

    /** What was written did not read back the same. */
    DAMAGED,

    /**
     * The folder is there and what Cuisson keeps in it is not, or belongs to another library. A
     * disk that did not mount looks exactly like this, so nothing is concluded from it.
     */
    ANOTHER_FOLDER,

    /** Written by a later Cuisson, in a way this one cannot read. */
    NEWER,

    OTHER,
}

class SyncException(val problem: SyncProblem, detail: String, cause: Throwable? = null) :
    Exception("$problem: $detail", cause)

data class RemoteFile(val name: String, val size: Long?, val isFolder: Boolean)

/**
 * A folder the user owns, wherever it is.
 *
 * Small on purpose. There is no renaming, no replacing on condition and no asking when a file
 * changed, because the servers found in people's homes do not agree on any of those. Apache
 * lets several writers through the same condition, others never read it, and a rename over a
 * file deletes it first. What is safe everywhere is a new file under a new name.
 *
 * Paths are relative, with "/" between the parts, and hold lowercase ASCII only.
 */
interface SyncFolder {
    /** What is in [path], or null when there is no such folder. */
    suspend fun list(path: String): List<RemoteFile>?

    /** The file's bytes, or null when it is not there. */
    suspend fun read(path: String): ByteArray?

    /** Writes a file whole. Only ever for a name that nothing else writes other bytes to. */
    suspend fun write(path: String, bytes: ByteArray)

    /** Removes a file. Not finding it is success. */
    suspend fun delete(path: String)

    /** Makes a folder whose parent exists. Finding it already there is success. */
    suspend fun makeFolder(path: String)
}
