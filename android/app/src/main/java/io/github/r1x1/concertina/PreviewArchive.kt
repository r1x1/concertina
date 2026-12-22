package io.github.r1x1.concertina

import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ArchiveMember(val path: String,val size: Long) {
    val name=path.substringAfterLast('/')
    val folder=path.substringBeforeLast('/',"")
}

/** Keep the central directory and the open descriptor, never a directory of extracted paths.
 * Member names are labels only. A tap copies at most one entry into a random private file. */
internal class PreviewArchive private constructor(
    private val zip: ZipFile,val members: List<ArchiveMember>,val partial: Boolean,val office: OfficeDocument?,
): FilePreview,AutoCloseable {
    override fun close()=zip.close()

    fun thumbnailData(member: ArchiveMember)=zip.readPart(member.path,8*1024*1024)

    suspend fun preview(cache: File,member: ArchiveMember,show: suspend (FilePreview)->Unit) {
        val entry=checkNotNull(zip.getEntry(member.path)) {"This entry is no longer available."}
        check(entry.size>=0L) {"Unknown archive entry size."}
        // The copy loop also enforces this ceiling by checking every write against entry.size.
        check(entry.size<=MAX_ENTRY_MIB*1024L*1024) {"This entry exceeds the $MAX_ENTRY_MIB MiB preview limit."}
        TemporaryDownloads.stage(cache) {staged->
            check(entry.size<=stagingBudget(staged.usableSpace)) {"Not enough temporary space for this entry."}
            zip.getInputStream(entry).use {input->
                staged.outputStream().use {out->
                    val buffer=ByteArray(32*1024)
                    var written=0L
                    while(true) {
                        currentCoroutineContext().ensureActive()
                        val length=input.read(buffer)
                        if(length<0) break
                        check(length<=entry.size-written) {"Invalid archive entry."}
                        if(written%(1024*1024)<length) {
                            check(entry.size-written<=stagingBudget(staged.usableSpace)) {"Not enough temporary space for this entry."}
                        }
                        written+=length
                        out.write(buffer,0,length)
                    }
                    check(written==entry.size) {"Incomplete archive entry."}
                }
            }
            showTemporaryPreview(staged,member.name,insideArchive=true,show)
        }
    }

    companion object {
        private const val MAX_ENTRY_MIB=128
        private const val MAX_ENTRIES=5000

        fun open(file: File,name: String=file.name): PreviewArchive {
            checkZipDirectory(file)
            val zip=ZipFile(file)
            try {
                val members=ArrayList<ArchiveMember>()
                val entries=zip.entries()
                val seen=HashSet<String>()
                var partial=false
                while(entries.hasMoreElements()) {
                    if(members.size>=MAX_ENTRIES) {partial=true;break}
                    val entry=entries.nextElement()
                    if(entry.isDirectory) continue
                    val name=entry.name
                    if(name.isBlank() || name.length>1024 || name.startsWith('/') || name.any(Char::isISOControl) ||
                        name.split('/','\\').any {it==".."} || !seen.add(name)) {
                        partial=true
                        continue
                    }
                    members.add(ArchiveMember(name,entry.size))
                }
                members.sortBy {it.path}
                val office=try {
                    when(name.substringAfterLast('.').lowercase()) {
                        "xlsx","xlsm" -> OfficePackage(zip).workbook()
                        "docx","docm" -> OfficePackage(zip).wordDocument()
                        "pptx","pptm" -> OfficePackage(zip).presentation()
                        else -> null
                    }
                } catch(_: Exception) {null} // Retain the package browser for large or malformed documents.
                return PreviewArchive(zip,members,partial,office)
            } catch(error: Throwable) {
                zip.close()
                throw error
            }
        }
    }
}
