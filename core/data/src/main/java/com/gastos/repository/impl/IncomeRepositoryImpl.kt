package com.gastos.repository.impl

import androidx.room.withTransaction
import com.gastos.extension.runBestEffort
import com.gastos.local.database.AppDatabase
import com.gastos.domain.model.documentIdentity
import com.gastos.data.local.entity.toDomain
import com.gastos.data.local.entity.toEntity
import com.gastos.local.dao.IncomeDao
import com.gastos.domain.model.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import com.gastos.repository.IncomeRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.gastos.domain.review.InAppReviewTracker
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class IncomeRepositoryImpl @Inject constructor(
    private val incomeDao: IncomeDao,
    private val database: AppDatabase,
    private val reviewTracker: InAppReviewTracker?
) : IncomeRepository {

    constructor(
        incomeDao: IncomeDao,
        database: AppDatabase
    ) : this(incomeDao, database, null)

    override fun observeListEntries(): Flow<List<MovementListEntry>> =
        combine(incomeDao.observeListEntries(), database.invoiceDao().observeListEntries(InvoiceType.INGRESO)) { native, legacy ->
            (native.map { it.toListEntry(income = true) } + legacy.map { it.toListEntry(income = true, legacy = true) })
                .distinctBy { it.documentUuid }.sortedWith(compareByDescending<MovementListEntry> { it.date }.thenBy { it.documentUuid })
        }

    override fun getAllIncomes(): Flow<List<Income>> =
        combine(incomeDao.getAllIncomes(), database.invoiceDao().getInvoicesByType(InvoiceType.INGRESO)) { native, legacy ->
            mergeIncomes(legacy.map { it.toDomain() }, native.map { it.toDomain() })
        }

    override fun getIncomesByDateRange(startDate: Long, endDate: Long): Flow<List<Income>> =
        getAllIncomes().map { records -> records.filter { it.fecha in startDate..endDate } }

    override fun getIncomesByFuente(fuente: String): Flow<List<Income>> =
        getAllIncomes().map { records -> records.filter { it.fuente.orEmpty().contains(fuente, ignoreCase = true) } }

    override suspend fun getIncomeById(id: Long): Income? = if (id < 0)
        database.invoiceDao().getInvoiceById(-id)?.toDomain()?.takeIf { it.tipo == InvoiceType.INGRESO }?.asLegacyIncome()
        else incomeDao.getIncomeById(id)?.toDomain()

    override suspend fun insertIncome(income: Income): Long {
        val incomeId = database.withTransaction {
            DocumentGuard(database).check(income.documentIdentity())
            incomeDao.insertIncomeEntity(com.gastos.storage.CategoryCatalog(database).assign(income).toEntity().copy(updatedAt = System.currentTimeMillis()))
        }
        runBestEffort("Record income for review") { reviewTracker?.recordEntryCreated(LocalDate.now().toEpochDay()) }
        return incomeId
    }

    override suspend fun updateIncome(income: Income) {
        database.withTransaction {
            DocumentGuard(database).check(income.documentIdentity())
            if (income.id < 0) {
                val original = requireNotNull(database.invoiceDao().getInvoiceById(-income.id))
                check(original.tipo == InvoiceType.INGRESO && original.documentUuid == income.documentUuid)
                check(original.financialRevision == income.financialRevision) { "MOVEMENT_CHANGED" }
                val assigned: Income = com.gastos.storage.CategoryCatalog(database).assign(income)
                val invoice = original.toDomain().copy(categoryId = assigned.categoryId, subcategoryId = assigned.subcategoryId, financialRevision = original.financialRevision + 1, manualAmountAdjusted = income.manualAmountAdjusted, fecha = income.fecha, proveedor = income.concepto,
                    total = income.monto, moneda = income.moneda, categoria = income.categoria, subcategoria = income.subcategoria,
                    numeroFactura = income.evidence?.document?.number, nifEmisor = income.evidence?.document?.issuerTaxId,
                    ivaPercent = income.ivaPercent, irpfPercent = income.irpfPercent, taxes = income.taxes,
                    baseImponible = income.evidence?.document?.taxBase, cuotaIva = income.evidence?.document?.vatAmount,
                    evidence = income.evidence, notas = income.notas, updatedAt = System.currentTimeMillis())
                database.invoiceDao().updatePreservingImageState(invoice.toEntity())
            } else {
                val current = requireNotNull(incomeDao.getIncomeById(income.id))
                check(current.financialRevision == income.financialRevision) { "MOVEMENT_CHANGED" }
                incomeDao.updatePreservingImageState(com.gastos.storage.CategoryCatalog(database).assign(income).toEntity().copy(financialRevision = current.financialRevision + 1, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    override suspend fun updateImageSync(id: Long, documentUuid: String, sourceUri: String?, metadata: com.gastos.domain.model.DriveImageMetadata): Boolean =
        if (id < 0) database.invoiceDao().updateImageSync(-id, documentUuid, sourceUri, metadata.fileId, metadata.webViewLink,
            metadata.pending, metadata.accountId, metadata.contentHash, metadata.error) == 1
        else incomeDao.updateImageSync(id, documentUuid, sourceUri, metadata.fileId, metadata.webViewLink,
            metadata.pending, metadata.accountId, metadata.contentHash, metadata.error) == 1

    override suspend fun deleteIncome(income: Income) =
        if (income.id < 0) database.invoiceDao().deleteByIdentity(-income.id, income.documentUuid)
        else incomeDao.deleteByIdentity(income.id, income.documentUuid)

    override suspend fun getIncomeCount(): Int = getAllIncomes().first().size

    override suspend fun getTotalByDateRange(startDate: Long, endDate: Long): Double? =
        getIncomesByDateRange(startDate, endDate).first().takeIf { it.isNotEmpty() }?.sumOf { it.monto }
}
