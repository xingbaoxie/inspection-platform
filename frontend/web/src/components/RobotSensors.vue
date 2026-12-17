<template>
  <div class="sensor-list">
    <div v-for="(row, index) in sensorRows(live, elapsed)" :key="row.topic" class="reading">
      <span
        ><el-icon v-if="!technical"><component :is="icons[index]" /></el-icon>{{ row.name
        }}<small v-if="technical">{{ row.topic }}</small></span
      >
      <span class="value">{{ ageLabel(row.ms) }}</span>
      <b :class="{ warn: !row.ok }">{{ row.ok ? '及时' : row.ms == null ? '未知' : '滞后' }}</b>
    </div>
    <div class="reading">
      <span
        ><el-icon v-if="!technical"><Lightning /></el-icon>电池采样</span
      ><span class="value">{{ ageLabel(batteryAge) }}</span>
      <b :class="{ warn: batteryAge == null || batteryAge > 3000 }">{{ voltage(live, elapsed) }}</b>
    </div>
  </div>
</template>
<script setup lang="ts">
import { computed } from 'vue'
import { Aim, Odometer, Compass, VideoCamera, Lightning } from '@element-plus/icons-vue'
const icons = [Aim, Odometer, Compass, VideoCamera]
import type { LiveState } from '@/composables/useRobotLive'
import { ageLabel, sensorRows, voltage } from '@/utils/robotHealth'
const props = defineProps<{ live: LiveState; elapsed: number; technical?: boolean }>()
const batteryAge = computed(() =>
  props.live.health.battery ? props.live.health.battery.ageMs + props.elapsed : undefined
)
</script>
<style scoped>
.reading {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(72px, auto);
  gap: 10px;
  align-items: center;
  min-height: var(--reading-height, 49px);
  border-bottom: 1px solid #edf1f6;
  font-size: 14px;
  color: #263e5c;
  padding: 7px 0;
}
.reading:last-child {
  border: 0;
}
.reading .el-icon {
  vertical-align: middle;
  margin-right: 10px;
  color: #627ea1;
  font-size: 17px;
}
.value {
  font-variant-numeric: tabular-nums;
  color: #263e5c;
  font-weight: 500;
}
b {
  justify-self: end;
  color: #067252;
  background: #eaf8f3;
  border-radius: 20px;
  padding: 2px 9px;
  font-weight: 600;
  font-size: 12px;
}
.warn {
  color: #925000;
  background: #fff3df;
}
small {
  display: block;
  color: #526781;
  overflow-wrap: anywhere;
  margin-top: 4px;
}
@media (max-width: 580px) {
  .reading {
    font-size: 13px;
    gap: 5px;
    grid-template-columns: minmax(0, 1fr) auto auto;
  }
}
</style>
