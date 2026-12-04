package com.example.data.storage

import com.example.data.local.SkillDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.model.InstalledSkill
import com.example.domain.model.SkillAssignment
import com.example.domain.model.SkillAssignmentScope
import com.example.domain.model.SkillExecutionHistoryEntry
import com.example.domain.model.SkillVersionRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface SkillRepository {
  fun observeInstalledSkills(): Flow<List<InstalledSkill>>
  suspend fun getInstalledSkills(): List<InstalledSkill>
  suspend fun getSkillById(skillId: String): InstalledSkill?
  suspend fun getSkillBySlug(slug: String): InstalledSkill?
  suspend fun saveSkill(skill: InstalledSkill)
  suspend fun saveSkillWithVersion(skill: InstalledSkill, version: SkillVersionRecord)
  suspend fun deleteSkillById(skillId: String)

  fun observeVersionsForSkill(skillId: String): Flow<List<SkillVersionRecord>>
  suspend fun getVersionsForSkill(skillId: String): List<SkillVersionRecord>
  suspend fun getVersionById(versionId: String): SkillVersionRecord?
  suspend fun saveVersion(version: SkillVersionRecord)

  fun observeAllAssignments(): Flow<List<SkillAssignment>>
  suspend fun getAllAssignments(): List<SkillAssignment>
  suspend fun getAssignmentsForSkill(skillId: String): List<SkillAssignment>
  suspend fun saveAssignment(assignment: SkillAssignment)
  suspend fun deleteAssignment(assignmentId: String)
  suspend fun deleteAssignmentByTuple(skillId: String, scope: SkillAssignmentScope, targetId: String)

  fun observeExecutionHistory(): Flow<List<SkillExecutionHistoryEntry>>
  suspend fun getExecutionHistory(): List<SkillExecutionHistoryEntry>
  suspend fun recordExecutionHistory(entry: SkillExecutionHistoryEntry)
  suspend fun clearExecutionHistory()
}

class RoomSkillRepository(
  private val skillDao: SkillDao,
) : SkillRepository {
  override fun observeInstalledSkills(): Flow<List<InstalledSkill>> =
    skillDao.observeInstalledSkills().map { list -> list.map { it.toDomain() } }

  override suspend fun getInstalledSkills(): List<InstalledSkill> =
    skillDao.getInstalledSkills().map { it.toDomain() }

  override suspend fun getSkillById(skillId: String): InstalledSkill? =
    skillDao.getSkillById(skillId)?.toDomain()

  override suspend fun getSkillBySlug(slug: String): InstalledSkill? =
    skillDao.getSkillBySlug(slug)?.toDomain()

  override suspend fun saveSkill(skill: InstalledSkill) {
    skillDao.upsertSkill(skill.toEntity())
  }

  override suspend fun saveSkillWithVersion(skill: InstalledSkill, version: SkillVersionRecord) {
    skillDao.saveSkillAndInitialVersion(skill.toEntity(), version.toEntity())
  }

  override suspend fun deleteSkillById(skillId: String) {
    skillDao.deleteSkillById(skillId)
  }

  override fun observeVersionsForSkill(skillId: String): Flow<List<SkillVersionRecord>> =
    skillDao.observeVersionsForSkill(skillId).map { list -> list.map { it.toDomain() } }

  override suspend fun getVersionsForSkill(skillId: String): List<SkillVersionRecord> =
    skillDao.getVersionsForSkill(skillId).map { it.toDomain() }

  override suspend fun getVersionById(versionId: String): SkillVersionRecord? =
    skillDao.getVersionById(versionId)?.toDomain()

  override suspend fun saveVersion(version: SkillVersionRecord) {
    skillDao.upsertVersion(version.toEntity())
  }

  override fun observeAllAssignments(): Flow<List<SkillAssignment>> =
    skillDao.observeAllAssignments().map { list -> list.map { it.toDomain() } }

  override suspend fun getAllAssignments(): List<SkillAssignment> =
    skillDao.getAllAssignments().map { it.toDomain() }

  override suspend fun getAssignmentsForSkill(skillId: String): List<SkillAssignment> =
    skillDao.getAssignmentsForSkill(skillId).map { it.toDomain() }

  override suspend fun saveAssignment(assignment: SkillAssignment) {
    skillDao.upsertAssignment(assignment.toEntity())
  }

  override suspend fun deleteAssignment(assignmentId: String) {
    skillDao.deleteAssignmentById(assignmentId)
  }

  override suspend fun deleteAssignmentByTuple(
    skillId: String,
    scope: SkillAssignmentScope,
    targetId: String,
  ) {
    skillDao.deleteAssignmentByTuple(skillId, scope.name, targetId)
  }

  override fun observeExecutionHistory(): Flow<List<SkillExecutionHistoryEntry>> =
    skillDao.observeExecutionHistory().map { list -> list.map { it.toDomain() } }

  override suspend fun getExecutionHistory(): List<SkillExecutionHistoryEntry> =
    skillDao.getExecutionHistory().map { it.toDomain() }

  override suspend fun recordExecutionHistory(entry: SkillExecutionHistoryEntry) {
    skillDao.insertExecutionHistory(entry.toEntity())
  }

  override suspend fun clearExecutionHistory() {
    skillDao.clearExecutionHistory()
  }
}
