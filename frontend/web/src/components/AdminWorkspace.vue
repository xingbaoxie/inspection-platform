<template>
  <div class="admin-workspace">
    <PageHeader :title="title" :breadcrumbs="[{ label: category || '系统管理' }, { label: title }]">
      <template #actions><slot name="actions" /></template>
    </PageHeader>
    <section class="robot-banner overview">
      <h3>{{ summary }}</h3>
      <dl>
        <div v-for="metric in metrics" :key="metric.label">
          <dt>
            <el-icon><component :is="metric.icon" /></el-icon>
            {{ metric.label }}
          </dt>
          <dd>{{ ready ? metric.value : '—' }}</dd>
        </div>
      </dl>
      <svg aria-hidden="true" viewBox="0 0 400 180" class="illustration" fill="none">
        <defs>
          <linearGradient id="admin-edge" x2="0" y2="1">
            <stop stop-color="white" />
            <stop offset="1" stop-color="#6bcaff" />
          </linearGradient>
          <linearGradient id="admin-glass" x2="0.25" y2="1">
            <stop stop-color="#8bddff" />
            <stop offset="1" stop-color="#2073ff" stop-opacity=".4" />
          </linearGradient>
          <radialGradient id="admin-halo">
            <stop stop-color="#53eaff" stop-opacity=".75" />
            <stop offset="1" stop-color="#3596ff" stop-opacity="0" />
          </radialGradient>
        </defs>
        <ellipse cx="200" cy="105" rx="193" ry="95" fill="url(#admin-halo)" />
        <g stroke="#85e5ff">
          <ellipse cx="200" cy="124" rx="174" ry="48" opacity=".48" stroke-dasharray="5 6" />
          <ellipse cx="200" cy="124" rx="145" ry="40" opacity=".55" />
          <path d="M22 51h70l48 45h120l48-45h70M60 22h60l34 34h92l34-34h60" opacity=".38" />
          <g fill="#d7fbff">
            <circle cx="92" cy="51" r="3" />
            <circle cx="308" cy="51" r="3" />
            <circle cx="55" cy="124" r="3" />
            <circle cx="345" cy="124" r="3" />
          </g>
          <path d="M103 116v11q0 6 10 9l80 24q7 2 14 0l80-24q10-3 10-9v-11" fill="#1253b4" />
          <path
            d="M113 109l80-24q7-2 14 0l80 24q20 7 0 14l-80 24q-7 2-14 0l-80-24q-20-7 0-14Z"
            fill="url(#admin-glass)"
          />
          <ellipse cx="200" cy="114" rx="60" ry="17" stroke="white" opacity=".7" />
        </g>
        <g fill="url(#admin-glass)" stroke="url(#admin-edge)" stroke-width="2.5" stroke-linejoin="round">
          <g v-if="icon === 'Cpu'">
            <path
              v-for="n in 4"
              :key="n"
              :d="'M' + (150 + 20 * n) + ' 13v103 M145 ' + (16 + 20 * n) + 'h110'"
              stroke-width="5"
              stroke-linecap="round"
            />
            <rect x="159" y="23" width="82" height="82" rx="13" fill="#217dd2" />
            <rect x="168" y="32" width="64" height="64" rx="8" />
            <path
              d="M180 79l12-31 12 31m-19-10h14m17-21v31"
              stroke="white"
              stroke-width="5"
              stroke-linecap="round"
              fill="none"
            />
          </g>
          <g v-else-if="icon === 'User'">
            <path d="M136 97a24 24 0 0 1 48 0ZM216 97a24 24 0 0 1 48 0Z" />
            <circle cx="160" cy="54" r="14" />
            <circle cx="240" cy="54" r="14" />
            <path d="M163 113a37 37 0 0 1 74 0Z" fill="url(#admin-edge)" />
            <circle cx="200" cy="48" r="21" fill="url(#admin-edge)" />
          </g>
          <g v-else-if="icon === 'Lock'">
            <path d="M200 17Q224 33 245 33V58Q245 101 200 120Q155 101 155 58V33Q176 33 200 17Z" />
            <path d="M180 65l14 14 28-30" stroke="white" stroke-width="9" stroke-linecap="round" fill="none" />
          </g>
          <g v-else>
            <path d="M200 47v36m-55 0V66h110v17" stroke-width="4" />
            <rect x="176" y="18" width="48" height="31" rx="7" fill="url(#admin-edge)" />
            <rect v-for="x in [125, 180, 235]" :key="x" :x="x" y="82" width="40" height="30" rx="6" />
          </g>
        </g>
      </svg>
    </section>
    <section class="admin-list">
      <header>
        <h3>
          <el-icon><component :is="icon" /></el-icon>
          {{ listTitle }}
        </h3>
        <div class="admin-tools"><slot name="tools" /></div>
      </header>
      <slot />
    </section>
  </div>
</template>
<script setup lang="ts">
import PageHeader from '@/components/PageHeader.vue'
import '@/assets/admin.css'
defineProps<{
  title: string
  summary: string
  listTitle: string
  category?: string
  icon: 'User' | 'Lock' | 'Menu' | 'Cpu'
  ready: boolean
  metrics: { icon: string; label: string; value: number }[]
}>()
</script>
<style scoped src="@/assets/robot-banner.css"></style>
<style scoped>
.overview {
  padding: 24px 32px;
  margin-bottom: 16px;
  border-radius: 15px;
  box-shadow: 0 5px 16px #133b6814;
}
.overview h3 {
  font-size: 22px;
  color: white;
  margin: 0;
}
dl {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  width: 70%;
  margin: 20px 0 0;
}
dl div + div {
  padding-left: clamp(16px, 3vw, 54px);
  border-left: 1px solid #ffffff33;
}
dt {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #daecff;
}
dt .el-icon {
  color: #91e1ff;
  font-size: 17px;
}
dd {
  margin: 5px 0 0;
  font-size: 26px;
  font-weight: 700;
  line-height: 1.3;
}
.illustration {
  position: absolute;
  right: 1%;
  top: 0;
  height: 100%;
  width: 31%;
  z-index: -1;
}
@media (max-width: 1100px) {
  .overview {
    padding: 20px;
  }
  .illustration {
    width: 25%;
  }
  dl {
    width: 78%;
  }
  dl div + div {
    padding-left: 14px;
  }
}
@media (max-width: 900px) {
  .illustration {
    display: none;
  }
  dl {
    width: 100%;
  }
}
@media (max-width: 640px) {
  .overview h3 {
    font-size: 18px;
  }
  dl {
    grid-template-columns: repeat(2, 1fr);
    gap: 12px 0;
    margin-top: 12px;
  }
  dl div:nth-child(3) {
    border: 0;
    padding: 0;
  }
  dd {
    font-size: 21px;
  }
}
</style>
