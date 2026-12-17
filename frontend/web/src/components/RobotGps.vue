<template>
  <el-card shadow="never" class="detail-card location-card">
    <template #header>
      <div class="location-head">
        <span class="table-title">GPS 位置与轨迹</span>
        <div class="location-actions">
          <el-switch v-model="followRobot" inline-prompt active-text="跟随" inactive-text="跟随" />
          <el-button size="small" plain @click="fitMapToRobot">定位机器人</el-button>
          <el-button size="small" plain :disabled="!trackPoints.length" @click="fitMapToTrack">定位轨迹</el-button>
        </div>
      </div>
    </template>
    <div class="location-meta" v-if="selectedRobotLocation">
      <el-tag size="small" :type="selectedRobotLocation.realtime ? 'success' : 'warning'" effect="plain">
        {{ locationModeLabel(selectedRobotLocation) }}
      </el-tag>
      <span v-if="selectedRobotLocation.gnssFix">
        {{ GNSS_FIX_TYPE_LABELS[selectedRobotLocation.gnssFix.fixType] }}
        · 卫星 {{ selectedRobotLocation.gnssFix.satellites ?? '-' }} · HDOP
        {{ selectedRobotLocation.gnssFix.hdop ?? '-' }}
      </span>
    </div>
    <div class="track-toolbar">
      <el-input
        v-model="trackExecutionId"
        class="execution-filter"
        clearable
        size="small"
        placeholder="执行 ID（可选）"
      />
      <el-date-picker
        v-model="trackRange"
        type="datetimerange"
        range-separator="至"
        start-placeholder="开始时间"
        end-placeholder="结束时间"
        size="small"
      />
      <el-button size="small" type="primary" :loading="trackLoading" @click="queryTrack">查询轨迹</el-button>
      <el-button size="small" plain @click="clearTrack">清除</el-button>
    </div>
    <div class="location-map">
      <Map2D
        v-if="mapCenter"
        ref="mapRef"
        :center="mapCenter"
        :fallback-center="mapCenter"
        :robot-location="selectedRobotLocation"
        :robot-label="robot.name"
        :track-points="trackPoints"
        :show-track="trackPoints.length > 0"
        :follow-robot="followRobot"
      />
      <el-empty v-else description="等待机器人定位或轨迹数据" />
    </div>
  </el-card>
</template>
<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import Map2D from '@/components/Map2D.vue'
import { useRobotLocationStore } from '@/stores/robotLocation'
import type { Robot } from '@/types'
import type { RobotLocation, RobotTrackPoint } from '@/types/robotLocation'
import { GNSS_FIX_TYPE_LABELS, locationModeLabel, locationLatLng, trackPointLatLng } from '@/utils/robotLocation'
const props = defineProps<{ robot: Robot }>()
const selectedRobotId = computed(() => props.robot.id)
const locationStore = useRobotLocationStore()
locationStore.startRobotPolling(props.robot.id)
onUnmounted(() => {
  locationStore.stopPolling()
  locationStore.clearTrack(props.robot.id)
})
const mapRef = ref<InstanceType<typeof Map2D> | null>(null)
const followRobot = ref(false)
const trackLoading = ref(false)
const trackExecutionId = ref('')
const trackRange = ref<[Date, Date] | null>(defaultTrackRange())
const trackPoints = ref<RobotTrackPoint[]>([])

function defaultTrackRange(): [Date, Date] {
  const end = new Date()
  const start = new Date(end.getTime() - 60 * 60 * 1000)
  return [start, end]
}
const selectedRobotLocation = computed<RobotLocation | null>(() => {
  const robotId = selectedRobotId.value
  return robotId ? locationStore.getLocation(robotId) ?? null : null
})
const mapCenter = computed(() => {
  const point = trackPoints.value[0]
  return locationLatLng(selectedRobotLocation.value) ?? (point ? trackPointLatLng(point) : null)
})

async function queryTrack() {
  if (!selectedRobotId.value) return
  trackLoading.value = true
  try {
    const range = trackRange.value ?? defaultTrackRange()
    trackPoints.value = await locationStore.fetchTrack(selectedRobotId.value, {
      start: range[0].toISOString(),
      end: range[1].toISOString(),
      executionId: trackExecutionId.value.trim() || undefined,
      limit: 2000,
    })
    if (!trackPoints.value.length) ElMessage.info('该时间范围内暂无轨迹点')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '轨迹查询失败')
  } finally {
    trackLoading.value = false
  }
}

function clearTrack() {
  trackPoints.value = []
  if (selectedRobotId.value) locationStore.clearTrack(selectedRobotId.value)
}

function fitMapToRobot() {
  mapRef.value?.fitToRobot()
}

function fitMapToTrack() {
  mapRef.value?.fitToTrack()
}
</script>
<style scoped>
.location-card {
  margin-top: 14px;
}

.location-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.location-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.location-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
  font-size: 12px;
  color: var(--pi-muted);
}

.track-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.execution-filter {
  width: min(240px, 100%);
}

.location-map {
  height: 360px;
  border: 1px solid var(--pi-border-soft);
  border-radius: 8px;
  overflow: hidden;
}
</style>
