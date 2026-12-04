package com.example.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SkillDao {

  @Query("SELECT * FROM installed_skills ORDER BY updatedAtEpochMs DESC")
  fun observeInstalledSkills(): Flow<List<InstalledSkillEntity>>

  @Query("SELECT * FROM installed_skills ORDER BY updatedAtEpochMs DESC")
  suspend fun getInstalledSkills(): List<InstalledSkillEntity>

  @Query("SELECT * FROM installed_skills WHERE id = :skillId LIMIT 1")
  suspend fun getSkillById(skillId: String): InstalledSkillEntity?

  @Query("SELECT * FROM installed_skills WHERE slug = :slug LIMIT 1")
  suspend fun getSkillBySlug(slug: String): InstalledSkillEntity?

  @Upsert
  suspend fun upsertSkill(skill: InstalledSkillEntity)

  @Query("DELETE FROM installed_skills WHERE id = :skillId")
  suspend fun deleteSkillById(skillId: String)

  @Query("SELECT * FROM skill_versions WHERE skillId = :skillId ORDER BY createdAtEpochMs DESC")
  fun observeVersionsForSkill(skillId: String): Flow<List<SkillVersionEntity>>

  @Query("SELECT * FROM skill_versions WHERE skillId = :skillId ORDER BY createdAtEpochMs DESC")
  suspend fun getVersionsForSkill(skillId: String): List<SkillVersionEntity>

  @Query("SELECT * FROM skill_versions WHERE versionId = :versionId LIMIT 1")
  suspend fun getVersionById(versionId: String): SkillVersionEntity?

  @Upsert
  suspend fun upsertVersion(version: SkillVersionEntity)

  @Query("SELECT * FROM skill_assignments ORDER BY priority DESC, assignedAtEpochMs DESC")
  fun observeAllAssignments(): Flow<List<SkillAssignmentEntity>>

  @Query("SELECT * FROM skill_assignments ORDER BY priority DESC, assignedAtEpochMs DESC")
  suspend fun getAllAssignments(): List<SkillAssignmentEntity>

  @Query("SELECT * FROM skill_assignments WHERE skillId = :skillId ORDER BY assignedAtEpochMs DESC")
  suspend fun getAssignmentsForSkill(skillId: String): List<SkillAssignmentEntity>

  @Upsert
  suspend fun upsertAssignment(assignment: SkillAssignmentEntity)

  @Query("DELETE FROM skill_assignments WHERE id = :assignmentId")
  suspend fun deleteAssignmentById(assignmentId: String)

  @Query("DELETE FROM skill_assignments WHERE skillId = :skillId AND scope = :scope AND targetId = :targetId")
  suspend fun deleteAssignmentByTuple(skillId: String, scope: String, targetId: String)

  @Transaction
  suspend fun saveSkillAndInitialVersion(
    skill: InstalledSkillEntity,
    version: SkillVersionEntity,
  ) {
    upsertSkill(skill)
    upsertVersion(version)
  }

  @Query("SELECT * FROM skill_execution_history ORDER BY timestampEpochMs DESC LIMIT 250")
  fun observeExecutionHistory(): Flow<List<SkillExecutionHistoryEntity>>

  @Query("SELECT * FROM skill_execution_history ORDER BY timestampEpochMs DESC LIMIT 250")
  suspend fun getExecutionHistory(): List<SkillExecutionHistoryEntity>

  @Upsert
  suspend fun insertExecutionHistory(entry: SkillExecutionHistoryEntity)

  @Query("DELETE FROM skill_execution_history")
  suspend fun clearExecutionHistory()
}
