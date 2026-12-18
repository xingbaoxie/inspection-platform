<template>
  <div class="ros-route-editor" :class="{ embedded, mapOnly }" @dragenter.prevent @dragover.prevent @drop.prevent="onDrop">
    <section class="workspace">
      <div class="toolbar">
        <input ref="jsonInputRef" type="file" accept=".json,application/json" hidden @change="onJsonChange" />
        <div class="toolbar-group">
          <el-button size="small" plain title="适应窗口" @click="fitMapToScreen"><el-icon><FullScreen /></el-icon>适应窗口</el-button>
          <el-button size="small" plain title="原始比例" @click="fitToScreen"><el-icon><ScaleToOriginal /></el-icon>原始比例</el-button>
          <el-button size="small" plain title="放大" aria-label="放大" @click="zoomIn"><el-icon><ZoomIn /></el-icon></el-button>
          <el-button size="small" plain title="缩小" aria-label="缩小" @click="zoomOut"><el-icon><ZoomOut /></el-icon></el-button>
        </div>
        <slot name="view-controls" />
        <div v-if="!mapOnly && !navigating && !calibration" class="mode-group">
          <button type="button" :class="{ active: mode === 'select' }" title="选择并拖动对象" @click="activateMode('select')"><el-icon><Mouse /></el-icon><span>选择</span></button>
          <button type="button" :class="{ active: mode === 'start' }" title="设置路线起点" @click="activateMode('start')"><el-icon><Flag /></el-icon><span>起点</span></button>
          <button type="button" :class="{ active: mode === 'target' }" title="添加巡检点" @click="activateMode('target')"><el-icon><MapLocation /></el-icon><span>巡检点</span></button>
          <button type="button" :class="{ active: mode === 'guide' }" title="添加引导点" @click="activateMode('guide')"><el-icon><Guide /></el-icon><span>引导点</span></button>
          <button type="button" :class="{ active: mode === 'yaw' }" title="设置点位朝向" @click="activateMode('yaw')"><el-icon><Position /></el-icon><span>方向</span></button>
          <button type="button" :class="{ active: mode === 'keepout' }" title="绘制禁行区域" @click="activateMode('keepout')"><el-icon><Warning /></el-icon><span>禁行区</span></button>
          <button type="button" :class="{ active: mode === 'pan' }" title="拖动画布" @click="activateMode('pan')"><el-icon><Rank /></el-icon><span>拖动</span></button>
          <button type="button" title="删除当前对象" :disabled="!canDeleteSelection" @click="deleteSelection"><el-icon><Delete /></el-icon><span>删除</span></button>
          <span class="mode-separator" />
          <button type="button" title="撤销" :disabled="!canUndo" @click="undo"><el-icon><RefreshLeft /></el-icon><span>撤销</span></button>
          <button type="button" title="重做" :disabled="!canRedo" @click="redo"><el-icon><RefreshRight /></el-icon><span>重做</span></button>
        </div>
      </div>

      <div ref="wrapRef" class="map-wrap">
        <canvas
          ref="canvasRef"
          :style="{ cursor: calibrationCursor }"
          @mousedown="onMouseDown"
          @mouseleave="onMouseLeave"
          @wheel="onWheel"
          @contextmenu.prevent
        />
        <div v-if="!mapLoaded" class="map-empty">
          <div class="map-empty-inner">
            <strong>请选择地图资产</strong>
            <span>从左侧选择用于标注的地图</span>
          </div>
        </div>
      </div>

      <div class="hud">
        <span>{{ mapInfo }}</span>
        <span>{{ cursorInfo }}</span>
        <span v-if="calibration">校正定位 · 雷达扫描</span>
        <span v-else-if="visibleLiveOverlay || navigating" class="route-live-legend">
          <template v-if="visibleLiveOverlay">
            <i />机器人
            <template v-if="visibleLiveOverlay.scan.length"><i class="scan-dot" />雷达扫描点</template>
            <template v-else>等待雷达扫描</template>
          </template>
          <span v-if="navigating">{{ visibleLiveOverlay?.execution?.plan ? 'Nav2 全局规划' : '暂无可核验路径' }}</span>
          <span v-else-if="visibleLiveOverlay?.preview" class="route-order preview-order">预览路径</span>
          <span v-else class="route-order">巡检顺序</span>
        </span>
      </div>
    </section>

    <aside v-if="navigating || calibration" class="sidebar navigation-panel">
      <div v-if="calibration" class="run-info">
        <strong>校正预览</strong>
        <dl v-if="calibration.pose" class="pose-preview">
          <div><dt>X 坐标</dt><dd>{{ calibration.pose.x.toFixed(2) }} m</dd></div>
          <div><dt>Y 坐标</dt><dd>{{ calibration.pose.y.toFixed(2) }} m</dd></div>
          <div><dt>车头朝向</dt><dd>{{ (calibration.pose.yaw * 180 / Math.PI).toFixed(1) }}°</dd></div>
        </dl>
        <div>请将雷达点与地图边界对齐，核对车头朝向。</div>
      </div>
      <div v-else class="run-info">
        <slot name="navigation-controls" />
        <p v-if="visibleLiveOverlay?.execution?.detour">当前规划绕行较远，请核对周边障碍。</p>
      </div>
    </aside>
    <aside v-show="!mapOnly && !navigating && !calibration" class="sidebar">
      <el-alert v-if="isLegacyDraft" type="warning" :closable="false" title="旧版草稿：保存后将转换为 v3，才能创建路线修订" />
      <el-tabs v-model="activeTab" class="config-tabs">
        <el-tab-pane label="对象" name="targets">
          <div class="tab-toolbar">
            <el-button size="small" @click="addTargetAtCenter">追加中心点</el-button>
            <el-button size="small" type="danger" plain :disabled="!targets.length" @click="confirmClearTargets">
              清空
            </el-button>
          </div>

          <div v-if="targets.length" class="target-list">
            <button
              v-for="(target, index) in targets"
              :key="target.id"
              type="button"
              class="target-item"
              :class="{ selected: selectedTargetId === target.id }"
              @click="selectTarget(target.id)"
            >
              <span class="target-badge">{{ index + 1 }}</span>
              <span class="target-summary">
                <strong>{{ target.name }}</strong>
                <small :class="{ 'camera-action':target.capturePhoto }">{{ target.detectionTemplateId !== undefined ? '拍照并识别' : target.capturePhoto ? '拍照留档' : '仅停留' }}</small>
                <small v-if="target.detectionTemplateId" class="rule-brief">{{targetRuleLabel(target)}}</small>
                <small>x {{ target.x.toFixed(2) }} · y {{ target.y.toFixed(2) }} · yaw {{ target.yaw.toFixed(1) }}</small>
              </span>
              <span class="target-actions" @click.stop>
                <el-button size="small" link title="上移" aria-label="上移" @click="moveTarget(target.id, -1)"><el-icon><Top /></el-icon></el-button>
                <el-button size="small" link title="下移" aria-label="下移" @click="moveTarget(target.id, 1)"><el-icon><Bottom /></el-icon></el-button>
                <el-button size="small" link type="danger" title="删除" aria-label="删除" @click="deleteTarget(target.id)"><el-icon><Delete /></el-icon></el-button>
              </span>
            </button>
          </div>
          <div v-else class="tab-empty">在地图上点击添加巡检点</div>

          <template v-if="selectedTarget">
            <div class="edit-block">
              <label>名称<el-input v-model="selectedTarget.name" size="small" @change="updateTargetField(selectedTarget.id, 'name', selectedTarget.name)" /></label>
              <div class="grid-2">
                <label>x<el-input-number v-model="selectedTarget.x" size="small" :step="0.001" controls-position="right" @change="updateTargetField(selectedTarget.id, 'x', selectedTarget.x)" /></label>
                <label>y<el-input-number v-model="selectedTarget.y" size="small" :step="0.001" controls-position="right" @change="updateTargetField(selectedTarget.id, 'y', selectedTarget.y)" /></label>
              </div>
              <div class="grid-2">
                <label>yaw(rad)<el-input-number v-model="selectedTarget.yaw" size="small" :step="0.001" controls-position="right" @change="updateTargetField(selectedTarget.id, 'yaw', selectedTarget.yaw)" /></label>
                <label>停留(s)<el-input-number v-model="selectedTarget.taskDuration" size="small" :step="0.1" controls-position="right" @change="updateTargetField(selectedTarget.id, 'taskDuration', selectedTarget.taskDuration)" /></label>
              </div>
              <label>行驶模式
                <el-radio-group size="small" :model-value="selectedTarget.travelMode ?? 'auto'" @change="updateTargetField(selectedTarget.id, 'travelMode', $event)">
                  <el-radio-button value="auto">自主导航</el-radio-button>
                  <el-radio-button value="fixed">固定路径跟踪</el-radio-button>
                </el-radio-group>
                <small class="mode-hint">从上一点到这里。固定段沿橙线行驶，遇阻暂停。</small>
              </label>
              <label>巡检动作
                <el-select :model-value="selectedTarget.detectionTemplateId !== undefined ? 'detect' : selectedTarget.capturePhoto ? 'photo' : 'stay'"
                  @change="setInspectionAction">
                  <el-option label="仅停留" value="stay" />
                  <el-option label="拍照留档" value="photo" />
                  <el-option label="拍照并识别" value="detect" />
                </el-select>
              </label>
              <template v-if="selectedTarget.detectionTemplateId !== undefined">
                <label>算法模型
                  <el-select :model-value="selectedTarget.detectionTemplateId" placeholder="选择已配置的算法模型"
                    no-data-text="请先在算法配置中添加模型"
                    @visible-change="$event && loadAlgorithmModels()" @change="updateTargetField(selectedTarget.id, 'detectionTemplateId', $event)">
                    <el-option v-for="model in algorithmModels" :key="model.id" :label="model.name" :value="model.id" />
                  </el-select>
                </label>
                <small v-if="activeModel && !enabledItems.length">请先为此模型添加并启用检测项，再发布路线。</small>
                <div v-for="item in enabledItems" :key="item.itemId" class="point-rule">
                  <strong>{{ item.name }} · 告警规则</strong>
                  <el-select :model-value="pointRule(item)?.mode || 'NONE'" aria-label="告警规则"
                    @change="setRule(item, { mode: $event })">
                    <el-option label="仅识别，不告警" value="NONE" />
                    <template v-if="['METER', 'METER_READING'].includes(item.type)">
                      <el-option label="读数大于 (>)" value="GT" />
                      <el-option label="读数等于 (=)" value="EQ" />
                      <el-option label="读数小于 (<)" value="LT" />
                    </template>
                    <template v-else-if="item.type === 'SWITCH_STATE'">
                      <el-option label="灯亮时告警" value="ON" />
                      <el-option label="灯灭时告警" value="OFF" />
                    </template>
                    <el-option v-else label="检测到目标时告警" value="FOUND" />
                  </el-select>
                  <template v-if="pointRule(item)">
                    <label v-if="['GT','EQ','LT'].includes(pointRule(item)!.mode)">读数阈值
                      <el-input-number :model-value="pointRule(item)?.value" :controls="false" placeholder="请输入阈值"
                        @change="setRule(item, { value: $event ?? undefined })" />
                    </label>
                    <label>告警级别
                      <el-select :model-value="pointRule(item)?.severity" @change="setRule(item, { severity: $event })">
                        <el-option v-for="(label, key) in ALARM_SEVERITY_LABELS" :key="key" :label="label" :value="key" />
                      </el-select>
                    </label>
                    <label>告警内容
                      <el-input :model-value="pointRule(item)?.message" type="textarea" :rows="2" maxlength="200"
                        placeholder="留空使用默认消息" @input="setRule(item, { message: $event })" />
                    </label>
                  </template>
                </div>
              </template>
            </div>
          </template>

          <slot name="point-controls" :point="selectedTarget" :detection-template="activeModel" />
          <p class="status" :class="targetStatus.kind">{{ targetStatus.text }}</p>
        </el-tab-pane>

        <el-tab-pane label="引导点" name="guides">
          <div class="guide-panel">
            <div class="guide-help">
              <strong>◆ 仅导航 · 共 {{ guidePlan.guides.length }} 个</strong>
              <div v-if="mode === 'guide'">点击连线切换路段，点击空白处添加引导点。点击巡检点或起点可切换到对应属性。</div>
              <div v-else-if="mode === 'select'">拖动菱形调整位置。要添加引导点，请先切换到引导点工具。</div>
              <div>到位确认后继续，不拍照、不检测。</div>
              <div v-if="mode === 'yaw'">拖动菱形设置车头方向，将关闭自动朝向。</div>
              <div v-if="!startPlaced || !targets.length">请先设置起点与巡检点。</div>
              <div v-else-if="!form.returnToStart">请在「路线」中勾选返航后设置返航路段。</div>
            </div>
            <el-alert v-if="guideError" type="warning" :closable="false" :title="guideError" />
            <div v-for="g in guidePlan.orphans" :key="g.id" class="guide-lost">
              {{ g.name }} · 路段失效
              <el-button link type="danger" title="删除" aria-label="删除" @click="editor.guides.remove(g.id)"><el-icon><Delete /></el-icon></el-button>
            </div>
            <template v-if="guideLeg">
              <strong>当前路段</strong>
              <el-select aria-label="当前路段" :model-value="guideLeg.to.id" @change="editor.guides.choose($event)">
                <el-option v-for="l in guidePlan.legs" :key="l.to.id" :label="l.label" :value="l.to.id" />
              </el-select>
              <div v-for="(g, i) in guideLeg.points" :key="g.id" class="guide-row" :class="{ chosen: guide?.id === g.id }">
                <button type="button" @click="editor.guides.choose(guideLeg.to.id, g.id)">
                  <span class="guide-badge"><b>{{ g.mark }}</b></span>
                  <strong>{{ g.name }}</strong>
                  <small>{{ g.x.toFixed(2) }} m · {{ g.y.toFixed(2) }} m</small>
                </button>
                <el-button link title="上移" :disabled="!i" @click="editor.guides.move(g.id, -1)"><el-icon><Top /></el-icon></el-button>
                <el-button link title="下移" :disabled="i === guideLeg.points.length - 1" @click="editor.guides.move(g.id, 1)"><el-icon><Bottom /></el-icon></el-button>
                <el-button link type="danger" title="删除" aria-label="删除" @click="editor.guides.remove(g.id)"><el-icon><Delete /></el-icon></el-button>
              </div>
              <div v-if="!guideLeg.points.length" class="guide-empty">本段直达，尚未设置引导点</div>
              <el-button v-if="mode !== 'guide'" plain @click="activateMode('guide')">在地图上添加引导点</el-button>
            </template>
            <div v-else class="guide-empty">请先添加巡检点</div>
            <el-form v-if="guide" :key="guide.id" label-position="top" size="small">
              <el-form-item label="名称">
                <el-input :model-value="guide.name" maxlength="40" @change="editor.guides.update({ name: $event.trim() || guide.name })" />
              </el-form-item>
              <el-form-item label="行驶模式">
                <el-radio-group size="small" :model-value="guide.travel_mode ?? 'auto'" @change="editor.guides.update({ travel_mode: $event === 'fixed' ? 'fixed' : undefined })">
                  <el-radio-button value="auto">自主导航</el-radio-button>
                  <el-radio-button value="fixed">固定路径跟踪</el-radio-button>
                </el-radio-group>
                <small class="mode-hint">从上一点到这里。固定段沿橙线行驶，遇阻暂停。</small>
              </el-form-item>
              <div class="grid-2">
                <el-form-item v-for="axis in axes" :key="axis" :label="axis.toUpperCase() + ' (m)'">
                  <el-input-number :model-value="guide.pose[axis]" :precision="3" :step="0.05" controls-position="right"
                    @change="setGuideCoordinate(axis, $event)" />
                </el-form-item>
              </div>
              <el-form-item label="车头朝向">
                <el-switch :model-value="guide.auto_yaw" active-text="自动朝向下一点" @change="editor.guides.update({ auto_yaw: Boolean($event) })" />
                <span v-if="guide.auto_yaw" class="guide-angle">{{ (guide.pose.yaw * 180 / Math.PI).toFixed(1) }}</span>
                <el-input-number v-else :model-value="guide.pose.yaw * 180 / Math.PI" :precision="1"
                  :min="-180" :max="180" :step="5" controls-position="right" @change="setGuideCoordinate('yaw', $event)" /> °
              </el-form-item>
            </el-form>
          </div>
        </el-tab-pane>

        <el-tab-pane label="起点" name="start">
          <div class="edit-block">
            <label v-if="form.returnToStart">返航行驶模式
                <el-radio-group size="small" v-model="form.returnTravelMode" @change="syncForm">
                  <el-radio-button value="auto">自主导航</el-radio-button>
                  <el-radio-button value="fixed">固定路径跟踪</el-radio-button>
                </el-radio-group>
                <small class="mode-hint">从上一点到这里。固定段沿橙线行驶，遇阻暂停。</small>
            </label>
            <label>名称<el-input v-model="form.startName" size="small" @change="syncForm" /></label>
            <div class="grid-3">
              <label>x<el-input-number v-model="form.startX" size="small" :step="0.001" controls-position="right" @change="onFormFieldChange('startX', form.startX)" /></label>
              <label>y<el-input-number v-model="form.startY" size="small" :step="0.001" controls-position="right" @change="onFormFieldChange('startY', form.startY)" /></label>
              <label>yaw<el-input-number v-model="form.startYaw" size="small" :step="0.001" controls-position="right" @change="syncForm" /></label>
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane label="路线" name="route">
          <div class="edit-block">
            <label>路线名称<el-input v-model="form.routeName" size="small" @change="syncForm" /></label>
            <div class="grid-2">
              <label>路线 ID<el-input v-model="form.routeId" size="small" @change="onRouteIdChange" /></label>
              <label>默认路线<el-input :model-value="form.routeId" size="small" disabled /></label>
            </div>
            <div class="grid-2">
              <label>超时(s)<el-input-number v-model="form.goalTimeout" size="small" :step="1" controls-position="right" @change="syncForm" /></label>
              <label>失败重试<el-input-number v-model="form.maxRetries" size="small" :step="1" controls-position="right" @change="syncForm" /></label>
            </div>
            <label>
              失败策略
              <el-select v-model="form.failurePolicy" size="small" @change="syncForm">
                <el-option label="abort_and_return_home" value="abort_and_return_home" />
                <el-option label="abort" value="abort" />
              </el-select>
            </label>
            <div v-if="guidePlan.guides.length && form.failurePolicy === 'abort_and_return_home'" class="guide-help">
              含引导点时，巡检点重试失败会暂停，避免从未知位置直接返航。
            </div>
            <div class="check-row">
              <el-checkbox v-model="form.returnToStart" @change="syncForm">返航</el-checkbox>
              <el-checkbox v-model="form.loopEnabled" @change="syncForm">循环</el-checkbox>
            </div>
            <template v-if="form.loopEnabled">
              <div class="grid-2">
                <label>循环等待(s)<el-input-number v-model="form.loopWait" size="small" :step="1" controls-position="right" @change="syncForm" /></label>
                <label>循环次数<el-input-number v-model="form.maxCycles" size="small" :step="1" controls-position="right" @change="syncForm" /></label>
              </div>
            </template>
          </div>
        </el-tab-pane>

        <el-tab-pane label="禁行区" name="keepout">
          <p class="zone-help">每个禁行区必须是至少 3 个顶点构成的闭合 polygon。选择“禁行区”模式后，在地图点击追加顶点；可直接拖动顶点微调。</p>
          <div class="tab-toolbar">
            <el-button size="small" @click="addKeepoutZone">新增禁区</el-button>
            <el-button size="small" type="danger" plain :disabled="!activeKeepoutZone" @click="deleteActiveZone">删除禁区</el-button>
          </div>

          <div v-if="keepoutZones.length" class="target-list">
            <button
              v-for="zone in keepoutZones"
              :key="zone.id"
              type="button"
              class="target-item"
              :class="{ selected: activeZoneId === zone.id }"
              @click="selectZone(zone.id)"
            >
              <span class="target-badge">{{ zone.polygon.length }}</span>
              <span class="target-summary">
                <strong>{{ zone.name || zone.id }}</strong>
                <small class="zone-meta">{{ zone.id }} · {{ zone.enabled ? '启用' : '停用' }} · {{ zone.polygon.length }} 顶点</small>
              </span>
            </button>
          </div>

          <template v-if="activeKeepoutZone">
            <div class="edit-block">
              <label>名称<el-input :model-value="activeKeepoutZone.name" size="small" @change="onZoneFieldChange('name', $event)" /></label>
              <div class="grid-2">
                <label>ID<el-input :model-value="activeKeepoutZone.id" size="small" @change="onZoneFieldChange('id', $event)" /></label>
                <label>类型<el-input model-value="hard_keepout" size="small" disabled /></label>
              </div>
              <el-checkbox :model-value="activeKeepoutZone.enabled" @change="onZoneFieldChange('enabled', $event)">启用禁行区</el-checkbox>
              <label>边界补偿(m)
                <el-input-number
                  :model-value="activeKeepoutZone.maskPaddingM ?? map.resolution"
                  :min="0"
                  :max="map.resolution"
                  :step="map.resolution || 0.001"
                  size="small"
                  controls-position="right"
                  @change="onZoneFieldChange('maskPaddingM', $event ?? map.resolution)"
                />
              </label>
              <p class="zone-help">边界补偿仅用于禁行 polygon 栅格化；最终避让距离仍由 Nav2 InflationLayer 决定。</p>
              <div class="tab-toolbar">
                <el-button size="small" :disabled="!activeKeepoutZone.polygon.length" @click="deleteLastZonePoint">删除最后顶点</el-button>
                <el-button size="small" type="danger" plain :disabled="!activeKeepoutZone.polygon.length" @click="clearZonePoints">清空 polygon</el-button>
              </div>
              <div class="zone-points">
                <div v-for="(point, index) in activeKeepoutZone.polygon" :key="index" class="grid-3">
                  <label>#<el-input :model-value="String(index + 1)" size="small" disabled /></label>
                  <label>x<el-input-number :model-value="point.x" size="small" :step="0.001" controls-position="right" @change="updateZonePoint(activeKeepoutZone.id, index, 'x', $event ?? point.x)" /></label>
                  <label>y<el-input-number :model-value="point.y" size="small" :step="0.001" controls-position="right" @change="updateZonePoint(activeKeepoutZone.id, index, 'y', $event ?? point.y)" /></label>
                </div>
              </div>
            </div>
          </template>
          <p class="status">{{ zoneStatus }}</p>
          <el-divider content-position="left">车体模型</el-divider>
          <small>{{ rosorinBase ? 'ROSOrin · 路线校验轮廓' : '通用轮廓' }}</small>
          <el-checkbox v-model="showFootprint">检查选中点停车空间</el-checkbox>
          <el-checkbox v-model="showFootprintPadding">显示校验余量</el-checkbox>
          <p class="zone-help">按车体轮廓检查点位是否与障碍区、未知区或禁行区重叠。</p>
        </el-tab-pane>

        <el-tab-pane label="JSON" name="json">
          <textarea class="json-preview" readonly :value="jsonPreview" />
          <div class="json-actions">
            <el-button size="small" @click="copyJson">复制</el-button>
            <el-button size="small" type="primary" @click="downloadJson">下载 route.json</el-button>
          </div>
        </el-tab-pane>
      </el-tabs>
    </aside>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { classifyFootprint, describeMapClass } from '@/utils/route/routeSafety'
import { useRosMapRouteEditor } from '@/composables/useRosMapRouteEditor'
import { resourcesApi } from '@/api/resources'
import { ALARM_SEVERITY_LABELS } from '@/types'
import type { PointRule } from '@/types/routeExecutor'
import type { AlgorithmModel, DetectionItem } from '@/types'
import type { RouteExecutorDocument } from '@/types/routeExecutor'
import type { RobotCalibration, RobotPose, RouteOverlayMap, RouteRobotOverlay } from '@/composables/useRouteRobotOverlay'
import { fetchMapAssetFiles } from '@/utils/mapAsset'
import { downloadRouteJson } from '@/utils/routeExecutorJson'

const props = defineProps<{
  initialJson?: RouteExecutorDocument | null
  defaultRouteId?: string
  defaultRouteName?: string
  mapId?: string | null
  embedded?: boolean
  mapOnly?: boolean
  liveOverlay?: RouteRobotOverlay
  navigating?: boolean
  rosorinBase?: boolean
  calibration?: RobotCalibration
}>()

const emit = defineEmits<{
  change: [doc: RouteExecutorDocument]
  previewPose: [pose: RobotPose]
}>()

const canvasRef = ref<HTMLCanvasElement | null>(null)
const wrapRef = ref<HTMLElement | null>(null)
const jsonInputRef = ref<HTMLInputElement | null>(null)
const activeTab = ref('targets')
const history = ref<string[]>([])
const historyIndex = ref(-1)
const replayingHistory = ref(false)
let mapLoadVersion = 0
const loadedPlatformMap = shallowRef<RouteOverlayMap>()
const visibleLiveOverlay = computed(() => {
  if (loadedPlatformMap.value?.id && loadedPlatformMap.value.id === props.mapId) return props.liveOverlay
})

const editor = useRosMapRouteEditor(canvasRef, wrapRef, {
  initialJson: () => props.initialJson,
  defaultRouteId: props.defaultRouteId,
  defaultRouteName: props.defaultRouteName,
  onChange: handleEditorChange,
  onSelectPoint: kind => {
    activeTab.value = kind === 'guide' ? 'guides' : kind === 'target' ? 'targets' : 'start'
  },
  liveOverlay: () => visibleLiveOverlay.value,
  navigating: () => !!props.mapOnly || !!props.navigating,
  rosorinBase: () => !!props.rosorinBase,
  calibration: () => props.calibration,
  onPreviewPose: pose => emit('previewPose', pose),
})

const {
  map,
  form,
  mode,
  targets,
  keepoutZones,
  activeZoneId,
  selectedTargetId,
  cursorInfo,
  calibrationCursor,
  mapInfo,
  jsonPreview,
  isLegacyDraft,
  startPlaced,
  startHint,
  targetStatus,
  zoneStatus,
  showFootprint,
  showFootprintPadding,
  setMode,
  fitToScreen,
  fitMapToScreen,
  zoomIn,
  zoomOut,
  applyYamlText,
  applyPgmBuffer,
  importRouteJson,
  exportDocument,
  validateForExport,
  setMapAssetIdentity,
  onFormFieldChange,
  selectTarget,
  updateTargetField,
  moveTarget,
  deleteTarget,
  clearTargets,
  addTargetAtCenter,
  addKeepoutZone,
  selectZone,
  deleteActiveZone,
  deleteLastZonePoint,
  clearZonePoints,
  updateZoneField,
  updateZonePoint,
  onMouseDown,
  onMouseLeave,
  onWheel,
} = editor

const mapLoaded = computed(() => Boolean(map.pixels && map.width && map.height))

const selectedTarget = computed(() =>
  targets.value.find((t) => t.id === selectedTargetId.value) ?? null,
)
const activeKeepoutZone = computed(() =>
  keepoutZones.value.find((zone) => zone.id === activeZoneId.value) ?? null,
)
const canUndo = computed(() => historyIndex.value > 0)
const canRedo = computed(() => historyIndex.value >= 0 && historyIndex.value < history.value.length - 1)
const algorithmModels = ref<Pick<AlgorithmModel, 'id' | 'name' | 'items'>[]>([])
const activeModel = computed(() => algorithmModels.value.find(model => model.id === selectedTarget.value?.detectionTemplateId))
const enabledItems = computed(() => activeModel.value?.items.filter(item => item.enabled) ?? [])
function targetRuleLabel(target: typeof targets.value[number]) {
  const model=algorithmModels.value.find(m=>m.id===target.detectionTemplateId)
  const modes:Record<string,string>={ON:'灯亮',OFF:'灯灭',FOUND:'发现目标',GT:'大于',LT:'小于',EQ:'等于'}
  const rules=Object.values(target.alarmRules||{}).map(r=>(modes[r.mode]||r.mode)+(r.value??''))
  return (model?.name||target.detectionTemplateId)+' · '+(rules.length?rules.join('、')+'告警':'仅识别')
}
function pointRule(item: DetectionItem) {
  return selectedTarget.value?.alarmRules?.[item.itemId ?? '']
}
function setRule(item: DetectionItem, patch: Partial<PointRule>) {
  const point = selectedTarget.value
  if (!point || !item.itemId) return
  const rules = { ...point.alarmRules }
  if (patch.mode === 'NONE') delete rules[item.itemId]
  else rules[item.itemId] = Object.assign({ severity: 'MEDIUM' as const, message: '', mode: 'NONE' }, pointRule(item), patch)
  updateTargetField(point.id, 'alarmRules', rules)
}
async function loadAlgorithmModels() {
  try { algorithmModels.value = await resourcesApi.checkpointAlgorithmModels() }
  catch { ElMessage.error('算法模型加载失败，请重新打开列表重试') }
}
watch(() => targets.value.find(t=>t.detectionTemplateId!==undefined)?.detectionTemplateId, id => {
  if (id !== undefined && !algorithmModels.value.length) void loadAlgorithmModels()
}, { immediate: true })
function setInspectionAction(action: string) {
  if (!selectedTarget.value) return
  const id = selectedTarget.value.id
  if (action === 'detect') updateTargetField(id, 'detectionTemplateId', '')
  else updateTargetField(id, 'capturePhoto', action === 'photo')
}

const { plan: guidePlan, leg: guideLeg, selected: guide, error: guideError } = editor.guides
const axes = ['x', 'y'] as const
function setGuideCoordinate(axis: 'x' | 'y' | 'yaw', value?: number) {
  if (!guide.value || value == null || !Number.isFinite(value)) return
  editor.guides.update({ pose: { ...guide.value.pose, [axis]: axis === 'yaw' ? value * Math.PI / 180 : value } })
}
watch(activeTab, tab => {
  if (tab === 'guides') {
    if (!guide.value && mode.value !== 'yaw') setMode('guide')
  } else {
    editor.guides.selectedId.value = ''
    if (mode.value === 'guide') setMode('select')
    else editor.draw()
  }
})
const canDeleteSelection = computed(() => activeTab.value === 'guides' ? Boolean(guide.value) : activeTab.value === 'targets' ? Boolean(selectedTarget.value) : activeTab.value === 'keepout' ? Boolean(activeKeepoutZone.value) : false)

function historyEntry(document: RouteExecutorDocument) {
  return JSON.stringify({ document, startPlaced: startPlaced.value })
}

function resetHistory(document: RouteExecutorDocument | null | undefined) {
  history.value = document ? [historyEntry(document)] : []
  historyIndex.value = document ? 0 : -1
  replayingHistory.value = false
}

function handleEditorChange(document: RouteExecutorDocument) {
  emit('change', document)
  if (replayingHistory.value) {
    replayingHistory.value = false
    return
  }
  const serialized = historyEntry(document)
  const current = history.value[historyIndex.value]
  if (current === serialized) return
  const nextHistory = [...history.value.slice(0, historyIndex.value + 1), serialized].slice(-50)
  history.value = nextHistory
  historyIndex.value = nextHistory.length - 1
}

function activateMode(next: typeof mode.value) {
  setMode(next)
  if (next === 'guide') activeTab.value = 'guides'
  if (next === 'target') activeTab.value = 'targets'
  if (next === 'start') activeTab.value = 'start'
  if (next === 'keepout') activeTab.value = 'keepout'
}

function restoreHistory(index: number) {
  const entry = JSON.parse(history.value[index])
  historyIndex.value = index
  replayingHistory.value = true
  importRouteJson(entry.document, true, entry.startPlaced)
}

function undo() {
  if (canUndo.value) restoreHistory(historyIndex.value - 1)
}

function redo() {
  if (canRedo.value) restoreHistory(historyIndex.value + 1)
}

async function deleteSelection() {
  if (!canDeleteSelection.value) return
  try {
    await ElMessageBox.confirm(activeTab.value === 'guides' ? '确定删除当前引导点？' : activeTab.value === 'keepout' ? '确定删除当前禁行区？' : '确定删除当前巡检点？', '删除对象', { type: 'warning' })
  } catch {
    return
  }
  if (activeTab.value === 'guides' && guide.value) editor.guides.remove(guide.value.id)
  else if (activeTab.value === 'keepout') deleteActiveZone()
  else if (selectedTarget.value) deleteTarget(selectedTarget.value.id)
}

function syncForm() {
  editor.draw()
  emit('change', exportDocument())
}

function onRouteIdChange() {
  onFormFieldChange('routeId', form.routeId)
  emit('change', exportDocument())
}

function syncMapIdentity(imageSha256: string) {
  if (!map.yamlName || !map.width || !map.height) return
  setMapAssetIdentity({
    yaml: map.yamlName,
    image: map.image,
    resolution: map.resolution,
    origin: [...map.origin] as [number, number, number],
    width: map.width,
    height: map.height,
    image_sha256: imageSha256,
  })
}

async function loadPersistedMap(mapId?: string | null) {
  const version = ++mapLoadVersion
  loadedPlatformMap.value = undefined
  if (!mapId) return
  mapInfo.value = '正在从平台加载地图...'
  try {
    const files = await fetchMapAssetFiles(mapId)
    if (version !== mapLoadVersion) return
    applyYamlText(files.yamlText, files.yamlName)
    applyPgmBuffer(files.pgmBuffer, files.pgmName)
    syncMapIdentity(files.pgmSha256)
    resetHistory(exportDocument())
    if (files.yamlSha256) {
      loadedPlatformMap.value = { id: mapId, name: files.yamlName, yamlSha256: files.yamlSha256, pgmSha256: files.pgmSha256 }
    }
  } catch (error) {
    if (version !== mapLoadVersion) return
    mapInfo.value = '平台地图加载失败'
    ElMessage.error(error instanceof Error ? error.message : String(error))
  }
}

async function importRouteFile(file: File) {
  const doc = JSON.parse(await file.text())
  if (props.mapOnly || props.navigating || props.calibration) return
  if (props.mapId && loadedPlatformMap.value?.id !== props.mapId) throw new Error('请等待地图加载完成')
  if (props.mapId && doc?.version !== 3) throw new Error('无法核对旧版路线的地图，请导入含地图身份的 v3 路线')
  importRouteJson(doc)
}

async function onJsonChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  try {
    await importRouteFile(file)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : String(error))
  } finally {
    input.value = ''
  }
}

async function onDrop(event: DragEvent) {
  if (props.mapOnly || props.calibration || props.navigating) return
  const files = Array.from(event.dataTransfer?.files ?? [])
  if (files.some(file => /\.ya?ml$|\.pgm$/i.test(file.name))) {
    ElMessage.warning('请在建图管理的「地图与场景」中导入地图')
    return
  }
  const routeFiles = files.filter(file => /\.json$/i.test(file.name))
  if (!routeFiles.length) return
  try {
    for (const file of routeFiles) await importRouteFile(file)
    ElMessage.success('路线 JSON 已导入')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : String(error))
  }
}

function confirmClearTargets() {
  if (!targets.value.length) return
  ElMessageBox.confirm('确定清空全部巡检点？', '确认', { type: 'warning' })
    .then(() => clearTargets())
    .catch(() => {})
}

async function copyJson() {
  if (!ensureExportable()) return
  await navigator.clipboard.writeText(jsonPreview.value)
  ElMessage.success('已复制 JSON')
}

function downloadJson() {
  if (!ensureExportable()) return
  downloadRouteJson(exportDocument())
}

function ensureExportable() {
  if (startHint.value) {
    ElMessage.warning(startHint.value)
    return false
  }
  const problems = validateForExport()
  if (!problems.length) return true
  ElMessage.error(`不能保存或导出路线：${problems.join('；')}`)
  return false
}

function onZoneFieldChange(field: 'name' | 'id' | 'enabled' | 'maskPaddingM', value: string | number | boolean) {
  const zone = activeKeepoutZone.value
  if (!zone) return
  try {
    updateZoneField(zone.id, field, value)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : String(error))
  }
}

watch(() => props.mapId, (mapId) => void loadPersistedMap(mapId), { immediate: true })
watch(() => props.initialJson, (document) => resetHistory(document ?? exportDocument()), { immediate: true })

const clearanceHint = computed(() => {
  const pose = visibleLiveOverlay.value?.pose
  if (!props.rosorinBase || !pose || props.calibration || props.navigating) return ''
  const kind = classifyFootprint(map, keepoutZones.value, pose, true)
  return kind === 'free' || kind === 'unloaded' ? '' : `预计车身轮廓与${describeMapClass(kind)}重叠，请核对车位及周边净距`
})
defineExpose({
  guidePlan, guideError,
  selectedTarget, targets, keepoutZones, form, clearanceHint, startHint,
  loadedPlatformMap,
  exportDocument,
  validateForExport,
  downloadJson,
  openRouteImport: () => jsonInputRef.value?.click(),
})
</script>

<style scoped>
.route-live-legend { display: inline-flex; flex-shrink: 0; align-items: center; gap: 6px; }
.route-live-legend i { width: 10px; height: 10px; background: #00796b; clip-path: polygon(0 0, 100% 50%, 0 100%, 20% 50%); }
.route-live-legend .scan-dot { width: 6px; height: 6px; margin-left: 4px; clip-path: none; background: #c04b22; }
.route-order::before { content: ''; display: inline-block; width: 16px; margin: 0 6px 0 2px; vertical-align: middle; border-top: 2px dashed #2563eb; }

.route-order.preview-order::before { border-top: 3px solid #6946d1; }
.ros-route-editor {
  display: grid;
  grid-template-columns: minmax(420px, 1fr) 340px;
  gap: 0;
  height: clamp(520px, 72vh, 780px);
}

.ros-route-editor.mapOnly { grid-template-columns: minmax(0, 1fr); }

.ros-route-editor.embedded {
  min-height: 0;
}

.ros-route-editor.embedded .workspace {
  border: none;
  border-radius: 0;
}

.ros-route-editor.embedded .sidebar {
  border: none;
  border-left: 1px solid var(--pi-border-soft, #e4e7ed);
  border-radius: 0;
}

.workspace,
.sidebar {
  background: #fff;
  border: 1px solid var(--pi-border-soft, #e4e7ed);
  border-radius: 8px;
  min-height: 0;
  overflow: hidden;
}

.workspace {
  display: grid;
  grid-template-rows: auto 1fr auto;
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 10px;
  align-items: center;
  padding: 10px 12px;
  border-bottom: 1px solid var(--pi-border-soft, #ebeef5);
  background: #fafbfc;
}

.toolbar-group {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.toolbar-label {
  color: var(--pi-muted, #909399);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.04em;
  margin-right: 2px;
}

.mode-group {
  display: inline-flex;
  border: 1px solid #dcdfe6;
  border-radius: 8px;
  overflow: hidden;
  margin-left: auto;
  background: #fff;
}

.mode-group button {
  border: 0;
  background: #fff;
  min-width: 58px;
  min-height: 30px;
  font-size: 13px;
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}

.mode-group button + button {
  border-left: 1px solid #ebeef5;
}

.mode-group button:hover {
  background: #f5f7fa;
}

.mode-group button.active {
  background: #e6f4ff;
  color: var(--pi-primary, #1677ff);
  font-weight: 600;
}

.map-wrap {
  position: relative;
  min-height: 0;
  overflow: hidden;
  background: #eef2f6;
}

canvas {
  display: block;
  width: 100%;
  height: 100%;
  cursor: crosshair;
}

.map-empty {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  padding: 24px;
  pointer-events: none;
  background: repeating-linear-gradient(
    -45deg,
    rgba(0, 0, 0, 0.02),
    rgba(0, 0, 0, 0.02) 8px,
    rgba(0, 0, 0, 0.04) 8px,
    rgba(0, 0, 0, 0.04) 16px
  );
}

.map-empty-inner {
  display: grid;
  gap: 6px;
  padding: 16px 22px;
  border: 1px dashed #c0c4cc;
  border-radius: 10px;
  text-align: center;
  color: #606266;
  background: rgba(255, 255, 255, 0.88);
}

.map-empty-inner strong {
  font-size: 15px;
  color: #303133;
}

.map-empty-inner span {
  font-size: 13px;
  color: #909399;
}

.hud {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 12px;
  border-top: 1px solid #e4e7ed;
  color: #606266;
  font-size: 11px;
  font-family: Consolas, 'Courier New', monospace;
  background: #f5f7fa;
}

.sidebar {
  display: flex;
  flex-direction: column;
}

.config-tabs {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
}

.config-tabs :deep(.el-tabs__header) {
  margin: 0;
  padding: 0 12px;
  background: #fafbfc;
  border-bottom: 1px solid var(--pi-border-soft, #ebeef5);
}

.config-tabs :deep(.el-tabs__content) {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 12px;
}

.tab-toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
}

.target-list {
  display: grid;
  gap: 6px;
  margin-bottom: 12px;
}

.target-item {
  display: grid;
  grid-template-columns: 28px 1fr auto;
  gap: 8px;
  align-items: center;
  width: 100%;
  padding: 8px 10px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  background: #fff;
  cursor: pointer;
  text-align: left;
}

.target-item.selected {
  border-color: var(--pi-primary, #1677ff);
  background: #e6f4ff;
}

.target-badge {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: var(--pi-primary, #1677ff);
  color: #fff;
  display: grid;
  place-items: center;
  font-size: 12px;
  font-weight: 600;
}

.target-summary {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.target-summary strong {
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.target-summary small {
  color: #909399;
  font-size: 12px;
}

.target-actions {
  display: flex;
  gap: 2px;
}

.tab-empty {
  padding: 24px 8px;
  text-align: center;
  color: #c0c4cc;
  font-size: 13px;
}

.edit-block {
  display: grid;
  gap: 10px;
  padding-top: 4px;
}

.grid-2,
.grid-3 {
  display: grid;
  gap: 8px;
}

.grid-2 {
  grid-template-columns: 1fr 1fr;
}

.grid-3 {
  grid-template-columns: 1fr 1fr 1fr;
}

label {
  display: grid;
  gap: 4px;
  color: #606266;
  font-size: 12px;
}

.check-row {
  display: flex;
  gap: 16px;
}

.status {
  margin-top: 12px;
  color: #909399;
  font-size: 12px;
  line-height: 1.5;
}

.status.error {
  color: #f56c6c;
}

.zone-help {
  margin: 0 0 12px;
  color: #7a8895;
  font-size: 12px;
  line-height: 1.55;
}

.zone-meta {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.zone-points {
  display: grid;
  gap: 6px;
}

.config-tabs :deep(.el-checkbox) {
  margin: 2px 0;
}

.json-preview {
  width: 100%;
  height: 420px;
  resize: vertical;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 10px;
  font-family: Consolas, 'Courier New', monospace;
  font-size: 12px;
  background: #fafafa;
  color: #303133;
  box-sizing: border-box;
}

.json-actions {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}

@media (max-width: 1200px) {
  .ros-route-editor {
    grid-template-columns: 1fr;
    height: auto;
  }

  .ros-route-editor.embedded .sidebar {
    border-left: none;
    border-top: 1px solid var(--pi-border-soft, #e4e7ed);
  }

  .mode-group {
    margin-left: 0;
    width: 100%;
  }

  .mode-group button {
    flex: 1;
  }

  .map-wrap {
    min-height: 560px;
  }

  .config-tabs {
    height: 520px;
  }
}

/* Dense industrial route editor */
.ros-route-editor {
  grid-template-columns: minmax(430px, 1fr) 350px;
  height: clamp(600px, 70vh, 760px);
  color: #1d334f;
}

.workspace {
  position: relative;
  grid-template-rows: auto minmax(0, 1fr) 34px;
  background: #e9edf2;
}

.toolbar {
  position: relative;
  z-index: 4;
  flex-wrap: wrap;
  min-width: 0;
  padding: 8px 10px;
  border-bottom-color: #dbe3ed;
  background: #fbfcfe;
}

.toolbar-group {
  min-width: 0;
  gap: 6px;
}

.toolbar :deep(.el-button) {
  height: 30px;
  margin: 0;
  border-radius: 5px;
  color: #405a78;
}

.toolbar :deep(.el-button:hover) {
  color: #1768e5;
  background: #eef5ff;
}

.mode-group {
  position: absolute;
  z-index: 5;
  top: calc(100% + 10px);
  left: 8px;
  display: grid;
  width: 84px;
  margin: 0;
  border: 1px solid #cbd6e4;
  border-radius: 6px;
  overflow: hidden;
  background: rgba(255, 255, 255, 0.96);
  box-shadow: 0 4px 14px rgba(34, 55, 82, 0.12);
}

.mode-group button {
  display: grid;
  grid-template-columns: 18px 1fr;
  align-items: center;
  gap: 5px;
  min-width: 0;
  min-height: 42px;
  white-space: nowrap;
  padding: 0 6px;
  color: #40536b;
  font-size: 13px;
  text-align: left;
}

.mode-group button + button {
  border-top: 1px solid #e4eaf1;
  border-left: 0;
}

.mode-group button .el-icon {
  font-size: 18px;
}

.mode-group button.active {
  color: #1768e5;
  background: #eaf3ff;
  box-shadow: inset 3px 0 #1768e5;
}

.mode-group button:disabled {
  color: #aeb9c8;
  background: #f8fafc;
  cursor: not-allowed;
}

.mode-separator {
  height: 1px;
  margin: 5px 9px;
  background: #d9e1eb;
}

.map-wrap {
  margin: 7px;
  border: 1px solid #cbd5e1;
  background-color: #e9edf2;
  background-image:
    linear-gradient(rgba(118, 137, 160, .08) 1px, transparent 1px),
    linear-gradient(90deg, rgba(118, 137, 160, .08) 1px, transparent 1px);
  background-size: 24px 24px;
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, .45);
}

canvas {
  filter: drop-shadow(0 2px 4px rgba(28, 47, 70, .12));
}

.map-empty {
  background: transparent;
}

.map-empty-inner {
  border-radius: 6px;
}

.hud {
  align-items: center;
  min-width: 0;
  padding: 7px 11px;
  border-top-color: #d5dee9;
  color: #4b607b;
  background: #f8fafc;
  font-family: "SFMono-Regular", Consolas, "Liberation Mono", monospace;
  font-variant-numeric: tabular-nums;
}

.hud span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sidebar {
  border-left-color: #dbe3ed !important;
  background: #fff;
}

.config-tabs :deep(.el-tabs__header) {
  height: 47px;
  padding: 0 12px;
  border-bottom-color: #dbe3ed;
  background: #fbfcfe;
}

.config-tabs :deep(.el-tabs__nav-wrap::after) {
  height: 1px;
  background: #dbe3ed;
}

.config-tabs :deep(.el-tabs__item) {
  height: 47px;
  padding: 0 7px;
  color: #60748e;
  font-size: 12px;
  font-weight: 600;
}

.config-tabs :deep(.el-tabs__item.is-active) {
  color: #1768e5;
}

.config-tabs :deep(.el-tabs__content) {
  padding: 12px 10px 16px;
  scrollbar-color: #becadd transparent;
  scrollbar-width: thin;
}

.tab-toolbar {
  justify-content: flex-end;
  margin-bottom: 9px;
}

.target-list {
  gap: 6px;
  margin-bottom: 14px;
}

.target-item {
  min-height: 52px;
  padding: 7px 8px;
  border-color: #dfe6ef;
  border-radius: 6px;
}

.target-item:hover {
  border-color: #b8cae0;
  background: #f8fbff;
}

.target-item.selected {
  border-color: #5d9df6;
  background: #edf5ff;
  box-shadow: inset 3px 0 #1768e5;
}

.target-badge {
  width: 22px;
  height: 22px;
  background: #1768e5;
  font-size: 11px;
}

.target-summary strong {
  color: #253b57;
  font-size: 12px;
}

.target-summary small {
  color: #6d819b;
  font-family: "SFMono-Regular", Consolas, monospace;
  font-size: 10px;
  font-variant-numeric: tabular-nums;
}

.target-actions {
  opacity: 0;
  transition: opacity .15s ease;
}

.target-item:hover .target-actions,
.target-item.selected .target-actions {
  opacity: 1;
}

.target-actions :deep(.el-button) {
  width: 22px;
  height: 22px;
  margin: 0;
  padding: 0;
}

.edit-block {
  gap: 12px;
  padding: 12px 2px 0;
  border-top: 1px solid #e3e9f1;
}

.edit-block::before {
  content: "属性配置";
  color: #354c68;
  font-size: 12px;
  font-weight: 700;
}

label {
  color: #60748e;
  font-size: 11px;
}

.edit-block :deep(.el-input__wrapper),
.edit-block :deep(.el-select__wrapper) {
  min-height: 31px;
  border-radius: 5px;
}

.status {
  padding: 8px;
  border-radius: 5px;
  background: #f6f8fb;
}

.json-preview {
  border-radius: 5px;
  background: #f6f8fb;
  font-family: "SFMono-Regular", Consolas, monospace;
}

@media (max-width: 1200px) {
  .ros-route-editor {
    grid-template-columns: 1fr;
    height: auto;
  }

  .workspace {
    min-height: 600px;
  }

  .mode-group {
    top: calc(100% + 10px);
    width: 78px;
  }

  .config-tabs {
    height: 520px;
  }
}

@media (max-width: 680px) {
  .toolbar-group {
    display: none;
  }

  .workspace {
    min-height: 520px;
  }

  .mode-group {
    width: 42px;
  }

  .mode-group button {
    grid-template-columns: 1fr;
    justify-items: center;
  }

  .mode-group button span {
    display: none;
  }
}
.pose-preview {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 4px;
  margin: 10px 0;
  padding: 10px;
  background: #f1f6ff;
  border-radius: 6px;
  font-variant-numeric: tabular-nums;
}
.pose-preview dt { color: #526580; font-size: 12px; }
.pose-preview dd { margin: 2px 0 0; font-weight: 600; white-space: nowrap; }
.pose-preview div:last-child dd { color: #2563eb; }
.sidebar.navigation-panel { overflow-y: auto; }
.navigation-panel .run-info { position: sticky; top: 0; z-index: 1; background: #fff; }
.run-info { padding: 16px; font-size: 13px; color: #334155; line-height: 1.6; border-bottom: 1px solid #e2e8f0; }
.run-info p { margin: 10px 0 0; color: #b45309; }

.guide-panel { display: grid; gap: 10px; font-size: 13px; color: #294461; }
.guide-help, .guide-empty, .guide-lost { padding: 10px; border-radius: 7px; background: #f4f7fb; line-height: 1.65; color: #587088; font-size: 12px; }
.guide-help { background: #eefaf8; color: #25685e; }
.guide-help strong { display: block; margin-bottom: 4px; color: #00796b; font-size: 13px; }
.mode-hint { display: block; color: #62758d; font-size: 12px; line-height: 1.5; margin-top: 5px; }
.guide-lost { display: flex; justify-content: space-between; border: 1px solid #edc897; background: #fff8ed; color: #955209; }
.guide-row { display: flex; padding: 8px; border: 1px solid #dce5ef; border-radius: 7px; }
.guide-row.chosen { border-color: #0d9488; background: #f0fdfa; }
.guide-row > button:first-child { display: grid; grid-template-columns: 22px 1fr; align-items: center; column-gap: 9px; flex: 1; min-width: 0; border: none; background: transparent; text-align: left; color: #00796b; cursor: pointer; overflow-wrap: anywhere; }
.guide-badge { grid-row: span 2; display: grid; place-items: center; justify-self: center; width: 17px; height: 17px; border-radius: 3px; background: #00796b; color: white; transform: rotate(45deg); }
.guide-badge b { transform: rotate(-45deg); font: 700 11px/1 sans-serif; }
.guide-row small { display: block; margin-top: 4px; color: #5c708c; }
.guide-angle { margin-left: 10px; font-variant-numeric: tabular-nums; color: #00796b; }
.guide-panel :deep(.el-input-number) { max-width: 100%; }
.mode-group { max-height: calc(100vh - 230px); overflow-y: auto; }
</style>

<style scoped>
.target-summary .camera-action{color:#1360c4;font-weight:600}
.target-summary .rule-brief{color:#265a88;white-space:normal;line-height:1.5}
.point-rule{display:grid;gap:8px;padding:12px;background:#f2f7ff;border:1px solid #dae8fa;color:#16395c;border-radius:10px;min-width:0}
.point-rule label { display: grid; gap: 4px; }

</style>
