package com.gastos.repository.impl

import androidx.room.withTransaction
import com.gastos.domain.model.documentIdentity
import com.gastos.data.local.entity.toDomain
import com.gastos.data.local.entity.toEntity
import com.gastos.extension.runBestEffort
import com.gastos.local.dao.InvoiceDao
import com.gastos.local.dao.ProductDao
import com.gastos.local.database.AppDatabase
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.Product
import com.gastos.repository.InvoiceRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.gastos.domain.review.InAppReviewTracker
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InvoiceRepositoryImpl @Inject constructor(
    private val invoiceDao: InvoiceDao,
    private val productDao: ProductDao,
    private val database: AppDatabase,
    private val reviewTracker: InAppReviewTracker?
) : InvoiceRepository {

    constructor(
        invoiceDao: InvoiceDao,
        productDao: ProductDao,
        database: AppDatabase
    ) : this(invoiceDao, productDao, database, null)

    override fun observeListEntries(): Flow<List<com.gastos.domain.model.MovementListEntry>> =
        invoiceDao.observeListEntries(InvoiceType.GASTO).map { rows -> rows.map { it.toListEntry(income = false) } }

    override fun getAllInvoices(): Flow<List<Invoice>> =
        invoiceDao.getInvoicesByType(InvoiceType.GASTO).map { list -> list.map { it.toDomain() } }

    override fun getInvoicesByType(type: InvoiceType): Flow<List<Invoice>> =
        invoiceDao.getInvoicesByType(type).map { list -> list.map { it.toDomain() } }

    override fun getInvoicesByDateRange(startDate: Long, endDate: Long): Flow<List<Invoice>> =
        invoiceDao.getInvoicesByDateRange(startDate, endDate).map { list -> list.filter { it.tipo == InvoiceType.GASTO }.map { it.toDomain() } }

    override fun getInvoicesByProveedor(proveedor: String): Flow<List<Invoice>> =
        invoiceDao.getInvoicesByProveedor(proveedor).map { list -> list.filter { it.tipo == InvoiceType.GASTO }.map { it.toDomain() } }

    override suspend fun getInvoiceById(id: Long): Invoice? =
        invoiceDao.getInvoiceById(id)?.toDomain()

    override suspend fun insertInvoice(invoice: Invoice): Long =
        insertInvoiceWithProducts(invoice, emptyList())

    override suspend fun insertInvoiceWithProducts(invoice: Invoice, products: List<Product>): Long {
        val invoiceId = database.withTransaction {
            DocumentGuard(database).check(invoice.documentIdentity())
            val id = invoiceDao.insertInvoice(
                com.gastos.storage.CategoryCatalog(database).assign(invoice).toEntity().copy(updatedAt = System.currentTimeMillis())
            )
            if (products.isNotEmpty()) {
                productDao.insertProducts(products.map { it.copy(invoiceId = id).toEntity() })
            }
            id
        }
        runBestEffort("Record invoice for review") { reviewTracker?.recordEntryCreated(LocalDate.now().toEpochDay()) }
        return invoiceId
    }

    override suspend fun updateInvoice(invoice: Invoice) = updateInvoiceLines(invoice, emptyList())

    override suspend fun updateInvoiceLines(invoice: Invoice, changes: List<Product>) {
        database.withTransaction {
            DocumentGuard(database).check(invoice.documentIdentity())
            val current: com.gastos.data.local.entity.InvoiceEntity = requireNotNull(invoiceDao.getInvoiceById(invoice.id))
            check(current.financialRevision == invoice.financialRevision) { "MOVEMENT_CHANGED" }
            changes.forEach { line ->
                val old = requireNotNull(productDao.getProductById(line.id)).toDomain()
                require(old.invoiceId == invoice.id && line.invoiceId == invoice.id)
                require(line.descripcion.isNotBlank() && line.cantidad > 0 && line.cantidad.isFinite())
                // Correct a label or quantity without changing the amount or tax paid.
                require(old.copy(descripcion = line.descripcion, cantidad = line.cantidad,
                    precioUnitario = old.subtotal / line.cantidad) == line && line.precioUnitario.isFinite())
                productDao.updateProductEntity(line.toEntity())
            }
            invoiceDao.updatePreservingImageState(com.gastos.storage.CategoryCatalog(database).assign(invoice).toEntity().copy(
                financialRevision = current.financialRevision + 1, updatedAt = System.currentTimeMillis()))
        }
    }

    override suspend fun updateDriveMetadata(
        invoiceId: Long,
        fileId: String?,
        webViewLink: String?,
        pending: Boolean
    ) = invoiceDao.updateDriveMetadata(
        invoiceId = invoiceId,
        fileId = fileId,
        webViewLink = webViewLink,
        pending = pending,
        updatedAt = System.currentTimeMillis()
    )

    override suspend fun updateImageSync(id: Long, documentUuid: String, sourceUri: String?, metadata: com.gastos.domain.model.DriveImageMetadata): Boolean =
        invoiceDao.updateImageSync(id, documentUuid, sourceUri, metadata.fileId, metadata.webViewLink,
            metadata.pending, metadata.accountId, metadata.contentHash, metadata.error) == 1

    override suspend fun deleteInvoice(invoice: Invoice) =
        invoiceDao.deleteByIdentity(invoice.id, invoice.documentUuid)

    override suspend fun getInvoiceCount(): Int = invoiceDao.getInvoiceCount()

    override suspend fun getTotalByTypeAndDateRange(
        type: InvoiceType,
        startDate: Long,
        endDate: Long
    ): Double? = invoiceDao.getTotalByTypeAndDateRange(type, startDate, endDate)
}
