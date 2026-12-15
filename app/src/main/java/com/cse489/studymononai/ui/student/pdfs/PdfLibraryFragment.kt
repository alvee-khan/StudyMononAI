package com.cse489.studymononai.ui.student.pdfs

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cse489.studymononai.R
import com.cse489.studymononai.databinding.BottomSheetUploadPdfBinding
import com.cse489.studymononai.databinding.FragmentPdfLibraryBinding
import com.cse489.studymononai.databinding.ItemPdfDocumentBinding
import com.cse489.studymononai.model.PdfDocumentItem
import com.cse489.studymononai.ui.student.ai.AiStudioActivity
import com.cse489.studymononai.utils.CloudinaryUploader
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class PdfLibraryFragment : Fragment() {

    private var _binding: FragmentPdfLibraryBinding? = null
    private val binding get() = _binding!!

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }

    private val allAccessibleDocs = mutableListOf<PdfDocumentItem>()
    private val displayedDocs = mutableListOf<PdfDocumentItem>()
    private lateinit var adapter: PdfAdapter

    private val pickPdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            showUploadConfigSheet(uri)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPdfLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val currentUid = auth.currentUser?.uid.orEmpty()
        adapter = PdfAdapter(
            items = displayedDocs,
            currentUid = currentUid,
            onOpen = { doc -> openPdfUrl(doc.fileUrl) },
            onAiStudio = { doc ->
                startActivity(
                    Intent(requireContext(), AiStudioActivity::class.java).apply {
                        putExtra("SOURCE_ID", doc.id)
                    }
                )
            },
            onShareEdit = { doc -> showEditSharingSheet(doc) },
            onDelete = { doc -> confirmDeletePdf(doc) }
        )

        binding.rvPdfs.layoutManager = LinearLayoutManager(requireContext())
        binding.rvPdfs.adapter = adapter

        binding.btnUploadPdf.setOnClickListener {
            pickPdfLauncher.launch(arrayOf("application/pdf"))
        }

        binding.chipGroupFilter.setOnCheckedStateChangeListener { _, _ ->
            applyFilter()
        }
    }

    override fun onResume() {
        super.onResume()
        loadAccessiblePdfs()
    }

    private fun loadAccessiblePdfs() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        val myEmail = user.email.orEmpty().trim().lowercase(Locale.US)

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val snap = db.collection("documents").get().await()
                val accessible = snap.documents
                    .mapNotNull { it.toObject(PdfDocumentItem::class.java) }
                    .filter { doc ->
                        doc.uploaderUid == uid ||
                                doc.visibility == "PUBLIC" ||
                                (doc.visibility == "SHARED" && doc.allowedEmails.any {
                                    it.trim().lowercase(Locale.US) == myEmail
                                })
                    }
                    .sortedByDescending { it.createdAt }

                allAccessibleDocs.clear()
                allAccessibleDocs.addAll(accessible)
                applyFilter()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), e.localizedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applyFilter() {
        val uid = auth.currentUser?.uid.orEmpty()
        val myEmail = auth.currentUser?.email.orEmpty().trim().lowercase(Locale.US)

        val filtered = when (binding.chipGroupFilter.checkedChipId) {
            R.id.chipMine -> allAccessibleDocs.filter { it.uploaderUid == uid }
            R.id.chipPublic -> allAccessibleDocs.filter { it.visibility == "PUBLIC" }
            R.id.chipShared -> allAccessibleDocs.filter {
                it.uploaderUid != uid && docIsSharedWith(it, myEmail)
            }
            else -> allAccessibleDocs
        }

        displayedDocs.clear()
        displayedDocs.addAll(filtered)
        adapter.notifyDataSetChanged()
        binding.tvEmptyPdfs.visibility = if (displayedDocs.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun docIsSharedWith(doc: PdfDocumentItem, email: String): Boolean =
        doc.visibility == "SHARED" && doc.allowedEmails.any { it.trim().lowercase(Locale.US) == email }

    private fun showUploadConfigSheet(uri: Uri) {
        val fileName = CloudinaryUploader.getFileName(requireContext(), uri)
        val sheet = BottomSheetDialog(requireContext())
        val sheetBinding = BottomSheetUploadPdfBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        sheetBinding.etSheetPdfTitle.setText(fileName.removeSuffix(".pdf"))

        sheetBinding.chipGroupVisibility.setOnCheckedStateChangeListener { _, checkedIds ->
            val selected = checkedIds.firstOrNull()
            sheetBinding.tilSheetAllowedEmails.visibility =
                if (selected == R.id.chipVisShared) View.VISIBLE else View.GONE
        }

        sheetBinding.btnSheetConfirmPdf.setOnClickListener {
            val title = sheetBinding.etSheetPdfTitle.text.toString().trim().ifEmpty { fileName }
            val subjectTitle = sheetBinding.etSheetPdfSubject.text.toString().trim().ifEmpty { "General" }
            val visibility = when (sheetBinding.chipGroupVisibility.checkedChipId) {
                R.id.chipVisPublic -> "PUBLIC"
                R.id.chipVisShared -> "SHARED"
                else -> "PRIVATE"
            }
            val emails = if (visibility == "SHARED") {
                sheetBinding.etSheetAllowedEmails.text.toString()
                    .split(",")
                    .map { it.trim().lowercase(Locale.US) }
                    .filter { it.isNotEmpty() }
            } else {
                emptyList()
            }
            sheet.dismiss()
            performUpload(uri, fileName, title, subjectTitle, visibility, emails)
        }

        sheet.show()
    }

    private fun performUpload(
        uri: Uri,
        fileName: String,
        title: String,
        subjectTitle: String,
        visibility: String,
        allowedEmails: List<String>
    ) {
        val user = auth.currentUser ?: return
        binding.progressUpload.visibility = View.VISIBLE
        binding.btnUploadPdf.isEnabled = false

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val uploadRes = CloudinaryUploader.uploadPdf(requireContext(), uri, fileName)
                val docRef = db.collection("documents").document()
                val pdfDoc = PdfDocumentItem(
                    id = docRef.id,
                    uploaderUid = user.uid,
                    uploaderName = user.displayName ?: user.email?.substringBefore("@") ?: "Student",
                    uploaderEmail = user.email.orEmpty().lowercase(Locale.US),
                    subjectTitle = subjectTitle,
                    title = title,
                    fileName = fileName,
                    fileSizeBytes = uploadRes.bytes,
                    fileUrl = uploadRes.secureUrl,
                    cloudinaryPublicId = uploadRes.publicId,
                    visibility = visibility,
                    allowedEmails = allowedEmails
                )
                docRef.set(pdfDoc).await()

                binding.progressUpload.visibility = View.GONE
                binding.btnUploadPdf.isEnabled = true
                Toast.makeText(requireContext(), "PDF uploaded successfully!", Toast.LENGTH_SHORT).show()
                loadAccessiblePdfs()
            } catch (e: Exception) {
                binding.progressUpload.visibility = View.GONE
                binding.btnUploadPdf.isEnabled = true
                AlertDialog.Builder(requireContext())
                    .setTitle("Upload Failed")
                    .setMessage(e.localizedMessage ?: "Could not upload PDF.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun showEditSharingSheet(doc: PdfDocumentItem) {
        val sheet = BottomSheetDialog(requireContext())
        val sheetBinding = BottomSheetUploadPdfBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        sheetBinding.tvPdfSheetHeading.text = "Sharing: ${doc.title}"
        sheetBinding.tilSheetPdfTitle.visibility = View.GONE
        sheetBinding.tilSheetPdfSubject.visibility = View.GONE
        sheetBinding.btnSheetConfirmPdf.text = "Update Permissions"

        when (doc.visibility) {
            "PUBLIC" -> sheetBinding.chipVisPublic.isChecked = true
            "SHARED" -> {
                sheetBinding.chipVisShared.isChecked = true
                sheetBinding.tilSheetAllowedEmails.visibility = View.VISIBLE
            }
            else -> sheetBinding.chipVisPrivate.isChecked = true
        }
        sheetBinding.etSheetAllowedEmails.setText(doc.allowedEmails.joinToString(", "))

        sheetBinding.chipGroupVisibility.setOnCheckedStateChangeListener { _, checkedIds ->
            sheetBinding.tilSheetAllowedEmails.visibility =
                if (checkedIds.firstOrNull() == R.id.chipVisShared) View.VISIBLE else View.GONE
        }

        sheetBinding.btnSheetConfirmPdf.setOnClickListener {
            val newVis = when (sheetBinding.chipGroupVisibility.checkedChipId) {
                R.id.chipVisPublic -> "PUBLIC"
                R.id.chipVisShared -> "SHARED"
                else -> "PRIVATE"
            }
            val newEmails = if (newVis == "SHARED") {
                sheetBinding.etSheetAllowedEmails.text.toString().split(",")
                    .map { it.trim().lowercase(Locale.US) }
                    .filter { it.isNotEmpty() }
            } else {
                emptyList()
            }
            sheet.dismiss()
            viewLifecycleOwner.lifecycleScope.launch {
                db.collection("documents").document(doc.id)
                    .update(mapOf("visibility" to newVis, "allowedEmails" to newEmails))
                    .await()
                loadAccessiblePdfs()
            }
        }

        sheet.show()
    }

    private fun confirmDeletePdf(doc: PdfDocumentItem) {
        AlertDialog.Builder(requireContext())
            .setTitle("Delete ${doc.title}?")
            .setMessage("This will permanently remove this PDF from StudyMonon.")
            .setPositiveButton("Delete") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    db.collection("documents").document(doc.id).delete().await()
                    loadAccessiblePdfs()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openPdfUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(requireContext(), "No PDF viewer or browser available.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private class PdfAdapter(
        private val items: List<PdfDocumentItem>,
        private val currentUid: String,
        private val onOpen: (PdfDocumentItem) -> Unit,
        private val onAiStudio: (PdfDocumentItem) -> Unit,
        private val onShareEdit: (PdfDocumentItem) -> Unit,
        private val onDelete: (PdfDocumentItem) -> Unit
    ) : RecyclerView.Adapter<PdfAdapter.VH>() {

        class VH(val binding: ItemPdfDocumentBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemPdfDocumentBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val doc = items[position]
            val isOwner = doc.uploaderUid == currentUid
            val sizeStr = CloudinaryUploader.formatFileSize(doc.fileSizeBytes)

            holder.binding.tvPdfTitle.text = doc.title
            holder.binding.tvPdfMeta.text =
                "${doc.subjectTitle} • $sizeStr • ${doc.visibility} • by ${doc.uploaderName}"

            holder.binding.btnSharePdf.visibility = if (isOwner) View.VISIBLE else View.GONE
            holder.binding.btnDeletePdf.visibility = if (isOwner) View.VISIBLE else View.GONE

            holder.binding.root.setOnClickListener { onOpen(doc) }
            holder.binding.btnAiPdf.setOnClickListener { onAiStudio(doc) }
            holder.binding.btnSharePdf.setOnClickListener { onShareEdit(doc) }
            holder.binding.btnDeletePdf.setOnClickListener { onDelete(doc) }
        }

        override fun getItemCount(): Int = items.size
    }
}