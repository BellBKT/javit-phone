extends Node3D

## BK v2.0.0 — Godot 4.4 AAA 3D Robot Stage (Option 2)
## Features for ALL 4 robots (BK, Gundam Unicorn, Hulkbuster, Arcee Prime):
## 1. Runtime GLB loader (res:// & Android external storage) with true AABB hero auto-fit (feet on y=0).
## 2. Automatic Seamless Loop Welder: quaternion-slerps every clip's tail back to frame 0 + stabilizes Hips X/Z drift -> ZERO snapping!
## 3. Native Godot 4.4 AnimationTree (AnimationNodeStateMachine 0.65s cubic cross-fade + Idle Calm Blender + TimeScale).
## 4. Native Godot 4.4 LookAtModifier3D chain (Spine2 -> Neck -> Head) tracking user touch/drag & 24kHz voice RMS nods.
## 5. Stark Holographic 3D Stage: ACES + HDR Glow/Bloom, 3 counter-rotating glowing floor rings, GPUParticles3D, 4-point dynamic lighting & soft shadows.

const HERO_TARGET_HEIGHT: float = 2.15
const HERO_MAX_WIDTH: float = 1.55

var bridge: Object = null

# Scene rig nodes
var camera: Camera3D
var world_env: WorldEnvironment
var env_res: Environment
var key_light: DirectionalLight3D
var rim_light: DirectionalLight3D
var fill_light: DirectionalLight3D
var floor_glow_light: OmniLight3D
var stage_turntable: Node3D
var model_holder: Node3D
var look_target: Marker3D

# Hologram rings & particles
var ring_outer: MeshInstance3D
var ring_mid: MeshInstance3D
var ring_inner: MeshInstance3D
var ring_mats: Array[StandardMaterial3D] = []
var particles: GPUParticles3D
var particle_mat: StandardMaterial3D

# Loaded avatar runtime handles
var current_model_root: Node3D = null
var anim_player: AnimationPlayer = null
var anim_tree: AnimationTree = null
var sm_playback: AnimationNodeStateMachinePlayback = null
var state_to_clip: Dictionary = {}
var has_multi_clips: bool = false
var look_modifiers: Array[LookAtModifier3D] = []
var robot_eye_height: float = 1.72

# Tuning & bridge parameters
var tuning_scale: float = 1.0
var tuning_y_offset: float = 0.0
var tuning_yaw_deg: float = 0.0
var procedural_enabled: bool = true
var stage_active: bool = true
var base_fit_scale: float = 1.0
var base_fit_offset: Vector3 = Vector3.ZERO

# Live AI state & voice
var desired_state: String = "IDLE"
var active_state: String = "IDLE"
var state_dwell_sec: float = 10.0
var micro_idle_timer: float = 0.0
var micro_idle_remaining: float = 0.0
var micro_idle_index: int = 0
var voice_rms_raw: float = 0.0
var voice_rms_smooth: float = 0.0
var theme_accent: Color = Color(0.0, 0.90, 1.0)
var current_rim_color: Color = Color(0.15, 0.92, 1.0)

# Camera, orbit & interactive touch Look-At
var elapsed_sec: float = 0.0
var orbit_yaw_rad: float = 0.0
var orbit_target_rad: float = 0.0
var orbit_idle_sec: float = 10.0
var touch_down_pos: Vector2 = Vector2.ZERO
var touch_down_ms: int = 0
var touch_dragging: bool = false
var touch_look_norm: Vector2 = Vector2.ZERO
var touch_look_hold_sec: float = 0.0
var touch_look_weight: float = 0.0

# Smoothed AnimationTree blend & speed
var cur_calm_blend: float = 0.0
var cur_time_scale: float = 0.95
var cam_pos_cur: Vector3 = Vector3(0.0, 1.24, 3.65)
var cam_look_cur: Vector3 = Vector3(0.0, 1.12, 0.0)


func _ready() -> void:
	_build_environment_and_lights()
	_build_hologram_stage()
	_build_camera_and_rig()
	_connect_android_bridge()


func _build_environment_and_lights() -> void:
	env_res = Environment.new()
	env_res.background_mode = Environment.BG_COLOR
	env_res.background_color = Color(0.012, 0.032, 0.075, 1.0)
	env_res.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env_res.ambient_light_color = Color(0.45, 0.56, 0.72)
	env_res.ambient_light_energy = 0.85
	env_res.tonemap_mode = Environment.TONE_MAPPER_ACES
	env_res.tonemap_exposure = 1.05
	# Real HDR Glow / Bloom tuned for Android GL Compatibility (OpenGL ES 3)
	env_res.glow_enabled = true
	env_res.glow_intensity = 0.92
	env_res.glow_strength = 0.95
	env_res.glow_bloom = 0.14
	env_res.glow_hdr_threshold = 0.72
	env_res.glow_blend_mode = Environment.GLOW_BLEND_MODE_ADDITIVE

	world_env = WorldEnvironment.new()
	world_env.environment = env_res
	add_child(world_env)

	# 1. Warm Cinematic Key Light with soft ground shadow
	key_light = DirectionalLight3D.new()
	key_light.light_color = Color(1.0, 0.97, 0.93)
	key_light.light_energy = 1.65
	key_light.shadow_enabled = true
	key_light.shadow_blur = 2.2
	key_light.shadow_opacity = 0.55
	key_light.rotation_degrees = Vector3(-34.0, -24.0, 0.0)
	add_child(key_light)

	# 2. Dynamic State-Reactive Metallic Rim Backlight
	rim_light = DirectionalLight3D.new()
	rim_light.light_color = Color(0.15, 0.92, 1.0)
	rim_light.light_energy = 1.95
	rim_light.shadow_enabled = false
	rim_light.rotation_degrees = Vector3(-16.0, 142.0, 0.0)
	add_child(rim_light)

	# 3. Cool Front-Side Fill Light (keeps metallic armor details legible)
	fill_light = DirectionalLight3D.new()
	fill_light.light_color = Color(0.58, 0.78, 1.0)
	fill_light.light_energy = 0.62
	fill_light.shadow_enabled = false
	fill_light.rotation_degrees = Vector3(-12.0, 52.0, 0.0)
	add_child(fill_light)

	# 4. Holographic Pedestal Under-Bounce Light (pulses live with 24kHz voice RMS)
	floor_glow_light = OmniLight3D.new()
	floor_glow_light.position = Vector3(0.0, 0.28, 0.42)
	floor_glow_light.light_color = Color(0.10, 0.88, 1.0)
	floor_glow_light.light_energy = 1.25
	floor_glow_light.omni_range = 4.6
	floor_glow_light.omni_attenuation = 1.4
	add_child(floor_glow_light)


func _build_hologram_stage() -> void:
	stage_turntable = Node3D.new()
	stage_turntable.name = "StageTurntable"
	add_child(stage_turntable)

	# Sleek dark reflective Stark pedestal disc (catches soft robot shadow + floor glow)
	var floor_mesh := CylinderMesh.new()
	floor_mesh.top_radius = 1.38
	floor_mesh.bottom_radius = 1.48
	floor_mesh.height = 0.06
	floor_mesh.radial_segments = 48
	var floor_mat := StandardMaterial3D.new()
	floor_mat.albedo_color = Color(0.025, 0.055, 0.11)
	floor_mat.metallic = 0.65
	floor_mat.roughness = 0.34
	floor_mesh.material = floor_mat

	var floor_node := MeshInstance3D.new()
	floor_node.mesh = floor_mesh
	floor_node.position = Vector3(0.0, -0.032, 0.0)
	stage_turntable.add_child(floor_node)

	# 3 Counter-Rotating Glowing Holographic Rings around the robot's feet
	ring_outer = _make_holo_ring(1.22, 1.26, 0.012, 2.2)
	ring_mid = _make_holo_ring(0.94, 0.975, 0.022, 1.8)
	ring_inner = _make_holo_ring(0.62, 0.65, 0.008, 2.5)
	stage_turntable.add_child(ring_outer)
	stage_turntable.add_child(ring_mid)
	stage_turntable.add_child(ring_inner)

	# Floating 3D Holographic Energy Motes (GPUParticles3D)
	particles = GPUParticles3D.new()
	particles.amount = 42
	particles.lifetime = 3.6
	particles.preprocess = 1.5
	particles.position = Vector3(0.0, 0.06, 0.0)

	var p_proc := ParticleProcessMaterial.new()
	p_proc.emission_shape = ParticleProcessMaterial.EMISSION_SHAPE_RING
	p_proc.emission_ring_radius = 1.12
	p_proc.emission_ring_inner_radius = 0.55
	p_proc.emission_ring_height = 0.15
	p_proc.direction = Vector3(0.0, 1.0, 0.0)
	p_proc.spread = 18.0
	p_proc.initial_velocity_min = 0.28
	p_proc.initial_velocity_max = 0.68
	p_proc.gravity = Vector3(0.0, 0.08, 0.0)
	p_proc.scale_min = 0.5
	p_proc.scale_max = 1.35
	particles.process_material = p_proc

	var p_mesh := SphereMesh.new()
	p_mesh.radius = 0.013
	p_mesh.height = 0.026
	p_mesh.radial_segments = 8
	p_mesh.rings = 4
	particle_mat = StandardMaterial3D.new()
	particle_mat.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	particle_mat.blend_mode = BaseMaterial3D.BLEND_MODE_ADD
	particle_mat.albedo_color = Color(0.25, 0.92, 1.0, 0.85)
	particle_mat.emission_enabled = true
	particle_mat.emission = Color(0.25, 0.92, 1.0)
	particle_mat.emission_energy_multiplier = 2.4
	p_mesh.material = particle_mat
	particles.draw_pass_1 = p_mesh
	stage_turntable.add_child(particles)

	model_holder = Node3D.new()
	model_holder.name = "ModelHolder"
	stage_turntable.add_child(model_holder)


func _make_holo_ring(inner_r: float, outer_r: float, y_pos: float, glow_energy: float) -> MeshInstance3D:
	var torus := TorusMesh.new()
	torus.inner_radius = inner_r
	torus.outer_radius = outer_r
	torus.rings = 56
	torus.ring_segments = 12

	var mat := StandardMaterial3D.new()
	mat.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	mat.blend_mode = BaseMaterial3D.BLEND_MODE_ADD
	mat.albedo_color = Color(0.15, 0.92, 1.0, 0.9)
	mat.emission_enabled = true
	mat.emission = Color(0.15, 0.92, 1.0)
	mat.emission_energy_multiplier = glow_energy
	torus.material = mat
	ring_mats.append(mat)

	var mi := MeshInstance3D.new()
	mi.mesh = torus
	mi.position = Vector3(0.0, y_pos, 0.0)
	mi.scale = Vector3(1.0, 0.25, 1.0)
	return mi


func _build_camera_and_rig() -> void:
	camera = Camera3D.new()
	camera.fov = 38.0
	camera.near = 0.08
	camera.far = 60.0
	camera.position = cam_pos_cur
	add_child(camera)
	camera.look_at(cam_look_cur, Vector3.UP)

	look_target = Marker3D.new()
	look_target.name = "LookTarget"
	look_target.position = Vector3(0.0, 1.72, 2.2)
	add_child(look_target)


func _connect_android_bridge() -> void:
	if Engine.has_singleton("BkGodotBridge"):
		bridge = Engine.get_singleton("BkGodotBridge")
		bridge.avatar_load.connect(_on_bridge_avatar_load)
		bridge.avatar_tuning.connect(_on_bridge_avatar_tuning)
		bridge.avatar_state.connect(_on_bridge_avatar_state)
		bridge.voice_rms.connect(_on_bridge_voice_rms)
		bridge.stage_active.connect(_on_bridge_stage_active)
		bridge.theme_accent.connect(_on_bridge_theme_accent)
		bridge.onGodotReady()
	else:
		# Standalone preview fallback
		_load_glb("res://models/bk_avatar.glb", true)


# ---- Android Bridge Signal Handlers ----

func _on_bridge_avatar_load(path: String, is_mixamo_bk: bool, s: float, y_off: float, yaw: float, proc: bool) -> void:
	tuning_scale = clampf(s, 0.45, 2.0)
	tuning_y_offset = clampf(y_off, -0.9, 0.9)
	tuning_yaw_deg = yaw
	procedural_enabled = proc
	_load_glb(path, is_mixamo_bk)


func _on_bridge_avatar_tuning(s: float, y_off: float, yaw: float, proc: bool) -> void:
	tuning_scale = clampf(s, 0.45, 2.0)
	tuning_y_offset = clampf(y_off, -0.9, 0.9)
	tuning_yaw_deg = yaw
	procedural_enabled = proc
	_apply_model_transform()
	_sync_look_modifiers_enabled()


func _on_bridge_avatar_state(state_name: String) -> void:
	var norm := state_name.strip_edges().to_upper()
	if norm.is_empty():
		norm = "IDLE"
	desired_state = norm
	_maybe_transition_state(true)


func _on_bridge_voice_rms(rms: float) -> void:
	voice_rms_raw = clampf(rms, 0.0, 1.0)


func _on_bridge_stage_active(active: bool) -> void:
	stage_active = active
	visible = active
	set_process(active)
	if particles:
		particles.emitting = active


func _on_bridge_theme_accent(r: float, g: float, b: float) -> void:
	theme_accent = Color(clampf(r, 0.0, 1.0), clampf(g, 0.0, 1.0), clampf(b, 0.0, 1.0))


# ---- Runtime GLB Loading, Auto-Fit, Seamless Loop Welder & AnimationTree ----

func _load_glb(path: String, _is_mixamo_bk: bool) -> void:
	_clear_current_model()

	var target_path := path
	if not FileAccess.file_exists(target_path):
		target_path = "res://models/bk_avatar.glb"
	if not FileAccess.file_exists(target_path):
		_report_error("Model file not found: " + path)
		return

	var bytes := FileAccess.get_file_as_bytes(target_path)
	if bytes.size() < 64:
		_report_error("Empty or corrupt GLB: " + target_path)
		return

	var gltf_doc := GLTFDocument.new()
	var gltf_state := GLTFState.new()
	var err := gltf_doc.append_from_buffer(bytes, "", gltf_state)
	if err != OK:
		_report_error("GLTF parse error %d for %s" % [err, target_path])
		return

	var root := gltf_doc.generate_scene(gltf_state)
	if root == null or not (root is Node3D):
		_report_error("Failed to generate 3D scene for " + target_path)
		return

	current_model_root = root as Node3D
	model_holder.add_child(current_model_root)

	# 1. Setup & weld animations first so AABB can be measured accurately
	anim_player = _find_animation_player(current_model_root)
	var anim_count := 0
	var welded_count := 0
	if anim_player != null:
		anim_count = anim_player.get_animation_list().size()
		welded_count = _weld_and_stabilize_animations(anim_player)
		_build_animation_tree(current_model_root, anim_player)

	# 2. Compute true world AABB and plant robot feet cleanly on y = 0.0
	current_model_root.force_update_transform()
	_compute_hero_auto_fit(current_model_root)
	_apply_model_transform()

	# 3. Attach native Godot 4.4 LookAtModifier3D chain (Spine2 -> Neck -> Head)
	var skel := _find_skeleton(current_model_root)
	var rigged_bones := 0
	if skel != null:
		rigged_bones = _attach_look_at_modifiers(skel)
	_sync_look_modifiers_enabled()

	# Reset state cleanly
	active_state = "IDLE"
	state_dwell_sec = 10.0
	micro_idle_timer = 0.0
	micro_idle_remaining = 0.0
	_travel_to_state(desired_state)

	if bridge != null:
		var detail := "weld=%d lookBones=%d" % [welded_count, rigged_bones]
		bridge.onAvatarLoaded(anim_count, detail)


func _clear_current_model() -> void:
	look_modifiers.clear()
	state_to_clip.clear()
	has_multi_clips = false
	anim_tree = null
	sm_playback = null
	anim_player = null
	if current_model_root != null:
		current_model_root.queue_free()
		current_model_root = null


func _compute_hero_auto_fit(root: Node3D) -> void:
	var meshes: Array[MeshInstance3D] = []
	_collect_meshes(root, meshes)

	var has_bounds := false
	var combined := AABB()
	var root_inv := root.global_transform.affine_inverse()

	for mi in meshes:
		if mi.mesh == null:
			continue
		var local_aabb := mi.mesh.get_aabb()
		if local_aabb.size.length() < 0.0001:
			continue
		var xform := root_inv * mi.global_transform
		var transformed := _transform_aabb(local_aabb, xform)
		if not has_bounds:
			combined = transformed
			has_bounds = true
		else:
			combined = combined.merge(transformed)

	if not has_bounds or combined.size.y < 0.001:
		base_fit_scale = 1.0
		base_fit_offset = Vector3.ZERO
		robot_eye_height = 1.72
		return

	var h := maxf(combined.size.y, maxf(combined.size.x, combined.size.z) * 0.45)
	var w := maxf(combined.size.x, 0.001)
	var scale_h := HERO_TARGET_HEIGHT / h
	var scale_w := HERO_MAX_WIDTH / w
	base_fit_scale = minf(scale_h, scale_w)

	var center_x := combined.position.x + combined.size.x * 0.5
	var center_z := combined.position.z + combined.size.z * 0.5
	var min_y := combined.position.y
	# Plant feet cleanly at y = 0.0 and center X/Z on pedestal!
	base_fit_offset = Vector3(-center_x, -min_y, -center_z)
	robot_eye_height = clampf(combined.size.y * base_fit_scale * 0.82, 1.25, 2.05)


func _apply_model_transform() -> void:
	if current_model_root == null:
		return
	var s := base_fit_scale * tuning_scale
	current_model_root.scale = Vector3(s, s, s)
	current_model_root.position = Vector3(
		base_fit_offset.x * s,
		base_fit_offset.y * s + tuning_y_offset,
		base_fit_offset.z * s
	)
	current_model_root.rotation_degrees = Vector3(0.0, tuning_yaw_deg, 0.0)


func _weld_and_stabilize_animations(ap: AnimationPlayer) -> int:
	var welded := 0
	var names := ap.get_animation_list()
	for anim_name in names:
		var anim := ap.get_animation(anim_name)
		if anim == null:
			continue
		anim.loop_mode = Animation.LOOP_LINEAR
		var dur := anim.length
		if dur < 0.35:
			continue

		# Weld last 0.44s (or 25% of short clips) seamlessly into frame 0 using cubic slerp!
		var weld_sec := minf(0.44, dur * 0.25)
		var weld_start := dur - weld_sec
		var touched := false

		for track_idx in range(anim.get_track_count()):
			var ttype := anim.track_get_type(track_idx)
			var kcount := anim.track_get_key_count(track_idx)
			if kcount < 3:
				continue

			if ttype == Animation.TYPE_ROTATION_3D:
				anim.track_set_interpolation_type(track_idx, Animation.INTERPOLATION_CUBIC)
				var q0: Quaternion = anim.track_get_key_value(track_idx, 0)
				for k in range(1, kcount):
					var tk := anim.track_get_key_time(track_idx, k)
					if tk >= weld_start:
						var u := clampf((tk - weld_start) / maxf(weld_sec, 0.001), 0.0, 1.0)
						var s := u * u * (3.0 - 2.0 * u)
						var qk: Quaternion = anim.track_get_key_value(track_idx, k)
						if qk.dot(q0) < 0.0:
							qk = -qk
						anim.track_set_key_value(track_idx, k, qk.slerp(q0, s))
				touched = true

			elif ttype == Animation.TYPE_POSITION_3D:
				anim.track_set_interpolation_type(track_idx, Animation.INTERPOLATION_CUBIC)
				var path_str := String(anim.track_get_path(track_idx)).to_lower()
				var is_hips := path_str.contains("hips")

				# Stabilize Mixamo Hips horizontal X/Z drift so state switches NEVER teleport/lunge off pedestal!
				if is_hips:
					var base_v: Vector3 = anim.track_get_key_value(track_idx, 0)
					for k in range(kcount):
						var vk: Vector3 = anim.track_get_key_value(track_idx, k)
						vk.x = lerpf(base_v.x, vk.x, 0.28)
						vk.z = lerpf(base_v.z, vk.z, 0.28)
						anim.track_set_key_value(track_idx, k, vk)

				var v0: Vector3 = anim.track_get_key_value(track_idx, 0)
				for k in range(1, kcount):
					var tk := anim.track_get_key_time(track_idx, k)
					if tk >= weld_start:
						var u := clampf((tk - weld_start) / maxf(weld_sec, 0.001), 0.0, 1.0)
						var s := u * u * (3.0 - 2.0 * u)
						var vk: Vector3 = anim.track_get_key_value(track_idx, k)
						anim.track_set_key_value(track_idx, k, vk.lerp(v0, s))
				touched = true

		if touched:
			welded += 1
	return welded


func _build_animation_tree(root: Node3D, ap: AnimationPlayer) -> void:
	var clip_names := ap.get_animation_list()
	if clip_names.is_empty():
		return

	has_multi_clips = clip_names.size() >= 2
	var upper_map: Dictionary = {}
	for n in clip_names:
		upper_map[String(n).strip_edges().to_upper()] = String(n)

	var all_states := ["IDLE", "LISTENING", "THINKING", "SPEAKING", "HAPPY", "CURIOUS", "ALERT", "SURPRISED", "WAVING"]
	for st in all_states:
		state_to_clip[st] = _resolve_clip_name(st, upper_map, String(clip_names[0]))

	# Build AnimationNodeStateMachine with smooth 0.65s cubic crossfade between ALL clips!
	# Use safe alphanumeric node keys (`clip_0`, `clip_1`, ...) so weird GLB names with `/` or `:` never fail!
	var sm := AnimationNodeStateMachine.new()
	var unique_clips: Array[String] = []
	var clip_to_key: Dictionary = {}
	for st in all_states:
		var c: String = state_to_clip[st]
		if not clip_to_key.has(c):
			var key := "clip_%d" % unique_clips.size()
			unique_clips.append(c)
			clip_to_key[c] = key
		state_to_clip[st] = clip_to_key[c]

	var xfade_curve := Curve.new()
	xfade_curve.add_point(Vector2(0.0, 0.0))
	xfade_curve.add_point(Vector2(0.5, 0.5))
	xfade_curve.add_point(Vector2(1.0, 1.0))

	for i in range(unique_clips.size()):
		var clip := unique_clips[i]
		var key: String = clip_to_key[clip]
		var anim_node := AnimationNodeAnimation.new()
		anim_node.animation = clip
		sm.add_node(key, anim_node, Vector2(160.0 * (i % 4), 120.0 * int(i / 4)))

	var idle_key: String = state_to_clip["IDLE"]
	var idle_raw_clip: String = unique_clips[0]
	for c in unique_clips:
		if clip_to_key[c] == idle_key:
			idle_raw_clip = c
			break

	var start_tr := AnimationNodeStateMachineTransition.new()
	start_tr.xfade_time = 0.35
	sm.add_transition("Start", idle_key, start_tr)

	for ca in unique_clips:
		var ka: String = clip_to_key[ca]
		for cb in unique_clips:
			var kb: String = clip_to_key[cb]
			if ka == kb:
				continue
			var tr := AnimationNodeStateMachineTransition.new()
			tr.xfade_time = 0.65
			tr.xfade_curve = xfade_curve
			sm.add_transition(ka, kb, tr)

	# Wrap StateMachine in BlendTree: StateMachine + Calm IDLE Anchor (Blend2) -> TimeScale -> Output
	var bt := AnimationNodeBlendTree.new()
	bt.add_node("StateMachine", sm, Vector2(-360, 0))

	var idle_anchor := AnimationNodeAnimation.new()
	idle_anchor.animation = idle_raw_clip
	bt.add_node("IdleAnchor", idle_anchor, Vector2(-360, 180))

	var calm_blend := AnimationNodeBlend2.new()
	bt.add_node("CalmBlend", calm_blend, Vector2(-120, 60))

	var time_scale := AnimationNodeTimeScale.new()
	bt.add_node("TimeScale", time_scale, Vector2(100, 60))

	bt.connect_node("CalmBlend", 0, "StateMachine")
	bt.connect_node("CalmBlend", 1, "IdleAnchor")
	bt.connect_node("TimeScale", 0, "CalmBlend")
	bt.connect_node("output", 0, "TimeScale")

	anim_tree = AnimationTree.new()
	anim_tree.name = "BkAnimationTree"
	root.add_child(anim_tree)
	anim_tree.anim_player = anim_tree.get_path_to(ap)
	anim_tree.tree_root = bt
	anim_tree.active = true

	sm_playback = anim_tree.get("parameters/StateMachine/playback") as AnimationNodeStateMachinePlayback
	if sm_playback != null:
		sm_playback.start(idle_key)
	anim_tree.set("parameters/CalmBlend/blend_amount", 0.0)
	anim_tree.set("parameters/TimeScale/scale", 0.95)


func _resolve_clip_name(state: String, upper_map: Dictionary, default_clip: String) -> String:
	if upper_map.has(state):
		return upper_map[state]
	for k in upper_map.keys():
		if String(k).contains(state):
			return upper_map[k]
	var fallbacks := {
		"WAVING": ["HAPPY", "AGREE", "SPEAKING", "IDLE"],
		"SURPRISED": ["ALERT", "POINT", "HAPPY", "IDLE"],
		"CURIOUS": ["THINKING", "STANDING", "LISTENING", "IDLE"],
		"SPEAKING": ["TALK", "HAPPY", "AGREE", "IDLE"],
		"HAPPY": ["AGREE", "LISTENING", "IDLE"],
		"ALERT": ["POINT", "SPEAKING", "IDLE"],
		"THINKING": ["NOD", "CURIOUS", "IDLE"],
		"LISTENING": ["MUSIC", "IDLE"],
		"IDLE": ["BREATH", "STAND"]
	}
	for fb in fallbacks.get(state, ["IDLE"]):
		if upper_map.has(fb):
			return upper_map[fb]
		for k in upper_map.keys():
			if String(k).contains(fb):
				return upper_map[k]
	return upper_map.get("IDLE", default_clip)


# ---- Native Godot 4.4 LookAtModifier3D Chain (Spine2 -> Neck -> Head) ----

func _attach_look_at_modifiers(skel: Skeleton3D) -> int:
	var head_idx := -1
	var neck_idx := -1
	var spine2_idx := -1
	var spine1_idx := -1

	for i in range(skel.get_bone_count()):
		var n := _norm_bone(skel.get_bone_name(i))
		if n.is_empty() or n.contains("end") or n.contains("top") or n.contains("nub") or n.contains("eye"):
			continue
		if head_idx < 0 and (n == "head" or n.ends_with("_head") or n == "bip01head"):
			head_idx = i
		elif neck_idx < 0 and (n == "neck" or n == "neck1" or n.ends_with("_neck") or n == "bip01neck"):
			neck_idx = i
		elif spine2_idx < 0 and (n == "spine2" or n == "upperchest" or n == "chest" or n == "spine02" or n == "spine002"):
			spine2_idx = i
		elif spine1_idx < 0 and (n == "spine1" or n == "spine01" or n == "spine001"):
			spine1_idx = i

	var spine_idx := spine2_idx if spine2_idx >= 0 else spine1_idx
	var added := 0

	# Parent-to-child order is mandatory for Godot 4.4 SkeletonModifier3D stack!
	if spine_idx >= 0:
		_add_look_mod(skel, spine_idx, 0.16, 16.0, 10.0)
		added += 1
	if neck_idx >= 0:
		_add_look_mod(skel, neck_idx, 0.30, 24.0, 16.0)
		added += 1
	if head_idx >= 0:
		_add_look_mod(skel, head_idx, 0.56, 36.0, 22.0)
		added += 1
	return added


func _add_look_mod(skel: Skeleton3D, bone_idx: int, inf: float, lim_primary_deg: float, lim_sec_deg: float) -> void:
	var mod := LookAtModifier3D.new()
	mod.bone = bone_idx
	mod.forward_axis = SkeletonModifier3D.BONE_AXIS_PLUS_Z
	mod.primary_rotation_axis = Vector3.AXIS_Y
	mod.use_secondary_rotation = true
	mod.use_angle_limitation = true
	mod.symmetry_limitation = true
	mod.primary_limit_angle = deg_to_rad(lim_primary_deg)
	mod.secondary_limit_angle = deg_to_rad(lim_sec_deg)
	mod.duration = 0.32
	mod.transition_type = Tween.TRANS_SINE
	mod.ease_type = Tween.EASE_OUT
	mod.influence = inf
	skel.add_child(mod)
	mod.target_node = mod.get_path_to(look_target)
	look_modifiers.append(mod)


func _sync_look_modifiers_enabled() -> void:
	for m in look_modifiers:
		if is_instance_valid(m):
			m.active = procedural_enabled


# ---- Touch Orbit + Interactive Look-At + Tap Greeting ----

func _input(event: InputEvent) -> void:
	if not stage_active:
		return
	var vp_size := get_viewport().get_visible_rect().size
	if vp_size.x < 1.0 or vp_size.y < 1.0:
		return

	if event is InputEventScreenTouch:
		var ev := event as InputEventScreenTouch
		var norm := Vector2((ev.position.x / vp_size.x) * 2.0 - 1.0, (ev.position.y / vp_size.y) * 2.0 - 1.0)
		if ev.pressed:
			touch_down_pos = ev.position
			touch_down_ms = Time.get_ticks_msec()
			touch_dragging = true
			touch_look_norm = norm
			touch_look_hold_sec = 3.2
		else:
			touch_dragging = false
			var dist := ev.position.distance_to(touch_down_pos)
			var dt_ms := Time.get_ticks_msec() - touch_down_ms
			if dist < 24.0 and dt_ms < 280:
				touch_look_norm = norm
				touch_look_hold_sec = 3.5
				if bridge != null:
					bridge.onAvatarTapped()

	elif event is InputEventScreenDrag:
		var ev := event as InputEventScreenDrag
		var norm := Vector2((ev.position.x / vp_size.x) * 2.0 - 1.0, (ev.position.y / vp_size.y) * 2.0 - 1.0)
		touch_look_norm = norm
		touch_look_hold_sec = 2.8
		orbit_target_rad = clampf(orbit_target_rad + ev.relative.x * 0.0075, -1.65, 1.65)
		orbit_idle_sec = 0.0


# ---- Per-Frame 60/120Hz Living Stage Simulation ----

func _process(delta: float) -> void:
	if not stage_active:
		return
	var dt := clampf(delta, 0.0, 0.1)
	elapsed_sec += dt
	state_dwell_sec += dt

	# 1. Smooth asymmetric 24kHz voice envelope
	var rms_speed := 15.0 if voice_rms_raw > voice_rms_smooth else 5.0
	voice_rms_smooth = _damp(voice_rms_smooth, voice_rms_raw, rms_speed, dt)

	# 2. State dwell + spontaneous micro-idle variety
	_maybe_transition_state(false)
	_tick_micro_idle(dt)

	# 3. Smooth AnimationTree CalmBlend & TimeScale
	if anim_tree != null:
		var target_calm := 0.0
		var target_speed := 0.95
		match active_state:
			"IDLE":
				target_calm = 0.0
				target_speed = 0.88 if micro_idle_remaining > 0.0 else 0.95
			"LISTENING":
				# Blend 42% calm IDLE into LISTENING so it sways gently & naturally with ZERO twitch!
				target_calm = 0.42 if has_multi_clips else 0.0
				target_speed = 0.65
			"THINKING":
				target_calm = 0.25 if has_multi_clips else 0.0
				target_speed = 0.80
			"SPEAKING":
				target_calm = 0.16 if has_multi_clips else 0.0
				target_speed = 0.94 + voice_rms_smooth * 0.14
			"CURIOUS":
				target_calm = 0.20 if has_multi_clips else 0.0
				target_speed = 0.84
			"HAPPY", "WAVING":
				target_calm = 0.08 if has_multi_clips else 0.0
				target_speed = 0.96
			"ALERT", "SURPRISED":
				target_calm = 0.10 if has_multi_clips else 0.0
				target_speed = 1.05

		cur_calm_blend = _damp(cur_calm_blend, target_calm, 3.8, dt)
		cur_time_scale = _damp(cur_time_scale, target_speed, 4.2, dt)
		anim_tree.set("parameters/CalmBlend/blend_amount", cur_calm_blend)
		anim_tree.set("parameters/TimeScale/scale", cur_time_scale)

	# 4. Spring-damped turntable orbit (gently glides back to hero front after 5.5s)
	if not touch_dragging:
		orbit_idle_sec += dt
		if orbit_idle_sec > 5.5:
			orbit_target_rad = _damp(orbit_target_rad, 0.0, 1.4, dt)
	orbit_yaw_rad = _damp(orbit_yaw_rad, orbit_target_rad, 6.5, dt)
	stage_turntable.rotation.y = orbit_yaw_rad

	# 5. Interactive LookAt Target (drives native Spine2 -> Neck -> Head LookAtModifier3D)
	if touch_look_hold_sec > 0.0:
		touch_look_hold_sec = maxf(0.0, touch_look_hold_sec - dt)
		touch_look_weight = _damp(touch_look_weight, 1.0, 8.5, dt)
	else:
		touch_look_weight = _damp(touch_look_weight, 0.0, 2.2, dt)

	var lx := sin(elapsed_sec * 0.41) * 0.34 + sin(elapsed_sec * 1.03) * 0.14
	var ly := robot_eye_height + sin(elapsed_sec * 0.63) * 0.08
	match active_state:
		"LISTENING":
			lx = sin(elapsed_sec * 0.85) * 0.16
			ly = robot_eye_height - 0.04 + voice_rms_smooth * 0.12
		"THINKING":
			lx = 0.45 + sin(elapsed_sec * 0.6) * 0.25
			ly = robot_eye_height + 0.32
		"SPEAKING":
			var talk_e := 0.25 + voice_rms_smooth * 0.75
			lx = sin(elapsed_sec * 1.55) * 0.36 * talk_e
			ly = robot_eye_height - sin(elapsed_sec * 5.2) * 0.16 * talk_e + voice_rms_smooth * 0.10
		"HAPPY", "WAVING":
			lx = sin(elapsed_sec * 2.0) * 0.38
			ly = robot_eye_height + 0.12 + sin(elapsed_sec * 4.0) * 0.10
		"ALERT", "SURPRISED":
			lx = sin(elapsed_sec * 5.0) * 0.22
			ly = robot_eye_height + 0.16

	if touch_look_weight > 0.005:
		var tx := touch_look_norm.x * 1.35
		var ty := robot_eye_height - touch_look_norm.y * 0.75
		lx = lerpf(lx, tx, touch_look_weight * 0.90)
		ly = lerpf(ly, ty, touch_look_weight * 0.85)

	var target_world := Vector3(lx, ly, 2.25)
	look_target.position = look_target.position.lerp(target_world, 1.0 - exp(-7.5 * dt))

	# 6. Cinematic Camera Dolly Zoom & subtle breathing
	var goal_cam := Vector3(0.0, 1.24, 3.68)
	var goal_look := Vector3(0.0, 1.12, 0.0)
	match active_state:
		"LISTENING":
			goal_cam = Vector3(0.0, 1.32, 3.22)
			goal_look = Vector3(0.0, 1.22, 0.0)
		"SPEAKING":
			goal_cam = Vector3(0.0, 1.30, 3.28 - voice_rms_smooth * 0.08)
			goal_look = Vector3(0.0, 1.20, 0.0)
		"THINKING":
			goal_cam = Vector3(0.16, 1.26, 3.76)
			goal_look = Vector3(0.0, 1.15, 0.0)
		"HAPPY", "WAVING":
			goal_cam = Vector3(0.0, 1.28, 3.42)
			goal_look = Vector3(0.0, 1.18, 0.0)
		"ALERT", "SURPRISED":
			goal_cam = Vector3(0.0, 1.28, 3.45)

	goal_cam.x += sin(elapsed_sec * 0.55) * 0.035
	goal_cam.y += sin(elapsed_sec * 0.85) * 0.02
	cam_pos_cur = cam_pos_cur.lerp(goal_cam, 1.0 - exp(-2.8 * dt))
	cam_look_cur = cam_look_cur.lerp(goal_look, 1.0 - exp(-3.2 * dt))
	camera.position = cam_pos_cur
	camera.look_at(cam_look_cur, Vector3.UP)

	# 7. Dynamic Stark Holographic Lighting, Pedestal Rings & Particles
	_update_lights_and_hologram(dt)


func _maybe_transition_state(immediate_check: bool) -> void:
	if desired_state == active_state:
		return
	var urgent := desired_state == "SPEAKING" or desired_state == "ALERT" or desired_state == "WAVING"
	if not urgent and state_dwell_sec < 0.72:
		return
	active_state = desired_state
	state_dwell_sec = 0.0
	micro_idle_timer = 0.0
	micro_idle_remaining = 0.0
	_travel_to_state(active_state)
	if immediate_check:
		pass


func _tick_micro_idle(dt: float) -> void:
	if not has_multi_clips or active_state != "IDLE":
		return
	if micro_idle_remaining > 0.0:
		micro_idle_remaining -= dt
		if micro_idle_remaining <= 0.0:
			_travel_to_state("IDLE")
			micro_idle_timer = 0.0
	else:
		micro_idle_timer += dt
		if micro_idle_timer >= 18.0:
			var picks := ["CURIOUS", "THINKING", "HAPPY"]
			var pick: String = picks[micro_idle_index % picks.size()]
			micro_idle_index += 1
			_travel_to_state(pick)
			micro_idle_remaining = 2.8


func _travel_to_state(state_name: String) -> void:
	if sm_playback == null:
		return
	var clip: String = state_to_clip.get(state_name, state_to_clip.get("IDLE", ""))
	if not clip.is_empty():
		sm_playback.travel(clip)


func _update_lights_and_hologram(dt: float) -> void:
	var target_col := theme_accent
	var rim_e := 1.85 + sin(elapsed_sec * 1.7) * 0.18
	var floor_e := 1.15 + sin(elapsed_sec * 1.7) * 0.15
	var ring_spin := 0.35

	match active_state:
		"LISTENING":
			target_col = Color(0.10, 1.0, 0.65)
			rim_e = 2.15 + voice_rms_smooth * 0.85
			floor_e = 1.55 + voice_rms_smooth * 0.75
			ring_spin = 0.95
		"THINKING":
			target_col = Color(0.55, 0.42, 1.0)
			rim_e = 2.25 + sin(elapsed_sec * 3.5) * 0.35
			floor_e = 1.45
			ring_spin = 1.35
		"SPEAKING":
			target_col = theme_accent.lerp(Color(0.35, 0.96, 1.0), 0.4)
			rim_e = 2.10 + voice_rms_smooth * 1.45
			floor_e = 1.45 + voice_rms_smooth * 1.35
			ring_spin = 1.15 + voice_rms_smooth * 1.1
		"HAPPY", "WAVING":
			target_col = Color(1.0, 0.80, 0.24)
			rim_e = 2.35
			floor_e = 1.65
			ring_spin = 1.1
		"ALERT", "SURPRISED":
			target_col = Color(1.0, 0.24, 0.20)
			rim_e = 2.50 + absf(sin(elapsed_sec * 8.0)) * 0.75
			floor_e = 1.80
			ring_spin = 1.8

	current_rim_color = current_rim_color.lerp(target_col, 1.0 - exp(-4.5 * dt))
	rim_light.light_color = current_rim_color
	rim_light.light_energy = _damp(rim_light.light_energy, rim_e, 7.0, dt)
	if active_state == "THINKING":
		rim_light.rotation_degrees.y = fmod(rim_light.rotation_degrees.y + dt * 62.0, 360.0)
	else:
		rim_light.rotation_degrees.y = _damp(rim_light.rotation_degrees.y, 142.0 + sin(elapsed_sec * 0.45) * 12.0, 2.5, dt)

	floor_glow_light.light_color = current_rim_color
	floor_glow_light.light_energy = _damp(floor_glow_light.light_energy, floor_e, 8.0, dt)

	# Spin & pulse 3D hologram pedestal rings
	ring_outer.rotation.y += dt * ring_spin
	ring_mid.rotation.y -= dt * ring_spin * 1.45
	ring_inner.rotation.y += dt * ring_spin * 2.1
	var pulse := 1.0 + voice_rms_smooth * 0.065 + sin(elapsed_sec * 2.2) * 0.012
	ring_inner.scale = Vector3(pulse, 0.25, pulse)

	var ring_glow := 1.85 + voice_rms_smooth * 1.45
	for rm in ring_mats:
		rm.albedo_color = Color(current_rim_color.r, current_rim_color.g, current_rim_color.b, 0.90)
		rm.emission = current_rim_color
		rm.emission_energy_multiplier = ring_glow

	if particle_mat != null:
		particle_mat.albedo_color = Color(current_rim_color.r, current_rim_color.g, current_rim_color.b, 0.85)
		particle_mat.emission = current_rim_color
		particle_mat.emission_energy_multiplier = 2.0 + voice_rms_smooth * 1.6
	if particles != null:
		particles.speed_scale = 0.85 + voice_rms_smooth * 1.15


# ---- Helpers ----

func _damp(cur: float, tgt: float, speed: float, dt: float) -> float:
	return cur + (tgt - cur) * (1.0 - exp(-speed * dt))


func _find_animation_player(node: Node) -> AnimationPlayer:
	if node is AnimationPlayer:
		return node as AnimationPlayer
	for c in node.get_children():
		var found := _find_animation_player(c)
		if found != null:
			return found
	return null


func _find_skeleton(node: Node) -> Skeleton3D:
	if node is Skeleton3D:
		return node as Skeleton3D
	for c in node.get_children():
		var found := _find_skeleton(c)
		if found != null:
			return found
	return null


func _collect_meshes(node: Node, out: Array[MeshInstance3D]) -> void:
	if node is MeshInstance3D:
		out.append(node as MeshInstance3D)
	for c in node.get_children():
		_collect_meshes(c, out)


func _transform_aabb(aabb: AABB, xform: Transform3D) -> AABB:
	var min_v := Vector3(INF, INF, INF)
	var max_v := Vector3(-INF, -INF, -INF)
	for i in range(8):
		var pt := xform * aabb.get_endpoint(i)
		min_v = min_v.min(pt)
		max_v = max_v.max(pt)
	return AABB(min_v, max_v - min_v)


func _norm_bone(raw: String) -> String:
	var s := raw.strip_edges().to_lower()
	var colon := s.rfind(":")
	if colon >= 0:
		s = s.substr(colon + 1)
	if s.begins_with("mixamorig_"):
		s = s.substr(10)
	elif s.begins_with("mixamorig"):
		s = s.substr(9)
	s = s.replace(".", "").replace("-", "_").replace(" ", "")
	return s.strip_edges()


func _report_error(msg: String) -> void:
	push_error("[BkStage] " + msg)
	if bridge != null:
		bridge.onAvatarLoadError(msg)
