package com.example.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.material.FluidState;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import com.example.SkinDeepState;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Skin Deep: o corpo do jogador local vira varios bloquinhos com as cores da skin.
 *
 * - Ao ativar, o corpo normal some aos poucos e os bloquinhos saem do chao e montam o jogador
 *   (de baixo para cima). Ao desativar, eles caem no chao, somem, e o corpo normal volta.
 * - Depois de montados, os bloquinhos seguem o modelo do jogo (todas as animacoes:
 *   andar, bater, quebrar, agachar...), porque usam a pose real das partes do modelo.
 * - As cores vem da textura da skin: cada bloquinho usa um unico texel em todas as faces.
 */
public final class BlockBody {
	/** Tamanho de cada bloquinho, em pixels da skin. */
	private static final float CELL = 1.0f;
	private static final float PX = 1.0f / 16.0f;
	/** Duracao da transformacao, em segundos. */
	private static final float DURATION = 1.6f;
	/** Janela de tempo (fracao do progresso) que cada bloquinho leva para chegar ao corpo. */
	private static final float TRAVEL = 0.5f;
	/** Tempo (fracao do progresso) que cada bloquinho leva para sair do chao antes de voar. */
	private static final float EMERGE = 0.12f;
	/** Quanto os bloquinhos crescem ao virar o corpo (1 = mesmo tamanho do chao). */
	private static final float BODY_GROW = 2.5f;
	/** Tamanho dos bloquinhos soltos no chao (relativo ao pixel). */
	private static final float GROUND_SCALE = 0.75f;
	/** Mesma ideia para a mao em primeira pessoa (fica perto da camera, entao precisa ser menor). */
	private static final float HAND_GROW = 1.0f;
	/** Na mao da primeira pessoa, o braco normal fica ate a transformacao passar deste ponto. */
	private static final float HAND_START = 0.12f;


	private static boolean active = false;
	private static float progress = 0.0f;
	private static long lastNanos = 0L;

	/** Pose no inicio do render da entidade (origem nos pes do jogador, sem rotacao). */
	private static final Matrix4f ENTITY_POSE = new Matrix4f();

	private static final List<Cube> WIDE = buildCubes(false);
	private static final List<Cube> SLIM = buildCubes(true);

	private BlockBody() {}

	// ---------------------------------------------------------------- estado

	private static List<Cube> cubesOf(Minecraft mc) {
		return sourceCubes(mc);
	}

	static List<Cube> sourceCubes(Minecraft mc) {
		return mc.player != null && mc.player.getSkin().model() == PlayerModelType.SLIM ? SLIM : WIDE;
	}

	/** Liga/desliga a transformacao: ao ligar os bloquinhos saem do chao; ao desligar eles se soltam e caem. */
	public static void toggle(Minecraft mc) {
		update();
		active = !active;
		if (active) {
			LooseCubes.ring(mc, cubesOf(mc));
		} else {
			LooseCubes.fall(mc, cubesOf(mc));
		}
	}

	/** O bloquinho esta na parte do corpo que estoura numa queda ate a altura affectY? (borda irregular) */
	static boolean shatterAffected(Cube c, float affectY) {
		return c.cy() < affectY + c.jy() * 8.0f;
	}

	/** Altura da superficie solida mais proxima abaixo de (x, y, z). */
	static double groundHeight(Minecraft mc, BlockPos.MutableBlockPos pos, double x, double y, double z) {
		int top = (int) Math.floor(y) + 1;
		for (int by = top; by > top - 8; by--) {
			pos.set(Math.floor(x), by, Math.floor(z));
			VoxelShape shape = mc.level.getBlockState(pos).getCollisionShape(mc.level, pos);
			if (!shape.isEmpty()) {
				return by + shape.max(Direction.Axis.Y);
			}
		}
		return y;
	}


	/** Avanca a transformacao pelo tempo real (suave entre os ticks). Pode ser chamado varias vezes. */
	public static void update() {
		long now = System.nanoTime();
		if (lastNanos == 0L) {
			lastNanos = now;
		}
		float dt = Math.min((now - lastNanos) / 1.0e9f, 0.1f);
		lastNanos = now;
		progress = Math.clamp(progress + (active ? dt : -dt) / DURATION, 0.0f, 1.0f);
		boatProg = Math.clamp(boatProg + (boatTarget ? dt : -dt) / BOAT_DURATION, 0.0f, 1.0f);
	}

	public static void captureEntityPose(PoseStack stack) {
		ENTITY_POSE.set(stack.last().pose());
	}

	public static boolean shouldReplace(AvatarRenderState state) {
		update();
		if (!hiding && !active && progress <= 0.0f) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && state.id == mc.player.getId();
	}

	/** Opacidade do corpo normal: 1 = totalmente visivel, 0 = sumiu. */
	public static float bodyAlpha() {
		return hiding ? 0.0f : 1.0f - smooth(progress / 0.7f);
	}

	/** Corpo de bloquinhos pausado: o jogador virou gosma (Symbiote), que desenha os proprios bloquinhos. */
	private static boolean suspended = false;

	public static void setSuspended(boolean s) {
		suspended = s;
	}

	/** Montado por inteiro (pronto para virar gosma). */
	public static boolean isAssembled() {
		return active && progress >= 0.95f && !boatTarget && !hiding && !suspended;
	}

	public static boolean isActive() {
		return active;
	}

	public static boolean handActive() {
		update();
		return progress >= HAND_START;
	}

	private static float smooth(float x) {
		x = Math.clamp(x, 0.0f, 1.0f);
		return x * x * (3.0f - 2.0f * x);
	}

	// ---------------------------------------------------------------- corpo

	/** Desenha os bloquinhos presos ao corpo (seguindo a pose do modelo) e os que estao voando de volta. */
	public static void submitBody(AvatarRenderState state, PlayerModel model, PoseStack stack,
			SubmitNodeCollector collector) {
		if (hiding || suspended) {
			return; // jogador morto: so ficam os bloquinhos espalhados no mundo
		}
		model.setupAnim(state); // pose completa, com todas as animacoes
		List<Cube> cubes = state.skin.model() == PlayerModelType.SLIM ? SLIM : WIDE;
		RenderType type = RenderTypes.entityCutout(state.skin.body().texturePath());

		final float age = state.ageInTicks;
		final int light = state.lightCoords;
		final Matrix4f entity = new Matrix4f(ENTITY_POSE);
		final double ex = state.x;
		final double ey = state.y;
		final double ez = state.z;
		final long nowN = System.nanoTime();

		simulateLag(cubes);
		final List<Hit> arrowHits = findArrowHits(Minecraft.getInstance(), age - (float) Math.floor(age), entity, ex, ey, ez);
		// Cerca/grade por perto: o corpo se divide em volta dos postes.
		final Minecraft mcNow = Minecraft.getInstance();
		final List<Post> posts = findPosts(mcNow, entity, ex, ey, ez);
		if (mcNow.player != null) {
			Vec3 mv = mcNow.player.getDeltaMovement();
			double sp = Math.hypot(mv.x, mv.z);
			if (sp > 0.03) {
				splitDirX = (float) (mv.x / sp);
				splitDirZ = (float) (mv.z / sp);
			} else {
				double yaw = Math.toRadians(mcNow.player.yBodyRot);
				splitDirX = (float) -Math.sin(yaw);
				splitDirZ = (float) Math.cos(yaw);
			}
		}
		final Vector3f dirR = entity.transformDirection(new Vector3f(splitDirX, 0.0f, splitDirZ)).normalize();
		final Vector3f upR = entity.transformDirection(new Vector3f(0.0f, 1.0f, 0.0f)).normalize();
		final Vector3f latR = new Vector3f(dirR).cross(upR).normalize();
		final float splitScale = entity.transformDirection(new Vector3f(1.0f, 0.0f, 0.0f)).length();
		final float bp = boatProg;
		final float partial = age - (float) Math.floor(age);
		final float boatYawRad = (float) Math.toRadians(boatYawPrev + (boatYaw - boatYawPrev) * partial);
		final BoatLayout boat = cubes == SLIM ? BOAT_SLIM : BOAT_WIDE;
		// Queda: tempo desde a batida no chao; o resto do corpo desce quando a parte de baixo estoura.
		final float shT = shatterStart == 0L ? -1.0f : (nowN - shatterStart) / 1.0e9f;
		final float shSev = shatterSeverity;
		final float shHold = shatterHold(shSev);
		final float shAffY = shatterSinkY;
		final boolean shActive = shT >= 0.0f && shT < shHold + SH_SPAN + SH_FLIGHT + 0.3f;
		final float shSink = shActive
			? shAffY * smooth(shT / 0.12f) * (1.0f - smooth((shT - shHold - SH_FLIGHT) / SH_SPAN)) : 0.0f;
		// Barco: casco com leve balanco e remos que remam quando voce anda.
		final Matrix4f boatM = new Matrix4f(entity).rotateY(-boatYawRad)
			.translate(0, 3 * PX, 0)
			.rotateX((float) Math.sin(age * 0.1f) * 0.03f)
			.rotateZ((float) Math.sin(age * 0.13f + 1.0f) * 0.035f)
			.translate(0, -3 * PX, 0)
			.scale(PX);
		final Matrix4f[] boatPad = new Matrix4f[2];
		final Quaternionf qHull = boatM.getNormalizedRotation(new Quaternionf());
		final Quaternionf[] qPad = new Quaternionf[2];
		for (int side = 0; side < 2; side++) {
			float sgn = side == 0 ? 1.0f : -1.0f;
			float t = paddlePrev[side] + (paddle[side] - paddlePrev[side]) * partial;
			float tip = (float) (Math.PI / 3 + (Math.PI / 12 - Math.PI / 3) * ((Math.sin(-t) + 1.0) / 2.0)); // ponta desce
			float sweep = (float) (-Math.PI / 4 + (Math.PI / 2) * ((Math.sin(-t + 1.0) + 1.0) / 2.0)); // vai e volta
			boatPad[side] = new Matrix4f(boatM).translate(sgn * 9, 8, 3)
				.rotateY(-sgn * sweep).rotateZ(-sgn * tip).rotateX((float) (Math.PI / 16));
			qPad[side] = boatPad[side].getNormalizedRotation(new Quaternionf());
		}
		final float[] lagXs = lagX;
		final float[] lagYs = lagY;
		final float[] lagZs = lagZ;

		// Matriz de cada parte: espaco dos bloquinhos (y para cima, frente +Z, pixels) -> espaco de render.
		Matrix4f base = new Matrix4f(stack.last().pose());
		Matrix4f[] frames = new Matrix4f[Part.values().length];
		frames[Part.HEAD.ordinal()] = partFrame(base, model.head);
		frames[Part.BODY.ordinal()] = partFrame(base, model.body);
		frames[Part.RIGHT_ARM.ordinal()] = partFrame(base, model.rightArm);
		frames[Part.LEFT_ARM.ordinal()] = partFrame(base, model.leftArm);
		frames[Part.RIGHT_LEG.ordinal()] = partFrame(base, model.rightLeg);
		frames[Part.LEFT_LEG.ordinal()] = partFrame(base, model.leftLeg);

		SubmitNodeCollector.CustomGeometryRenderer renderer = (pose, vc) -> {
			Matrix4f m = new Matrix4f();
			Quaternionf qFrame = new Quaternionf();
			Quaternionf qBody = new Quaternionf();
			Quaternionf qPiece = new Quaternionf();
			Quaternionf qSpin = new Quaternionf();
			Vector3f pb = new Vector3f();
			Vector3f pg = new Vector3f();
			Vector3f sc = new Vector3f();
			Vector3f pbt = new Vector3f();
			Quaternionf qBoat = new Quaternionf();
			final float worldPx = PX * 0.9375f;

			for (int i = 0; i < cubes.size(); i++) {
				Cube c = cubes.get(i);
				int st = LooseCubes.state(cubes, i, nowN);
				if (st == LooseCubes.LOOSE || st == LooseCubes.GONE) {
					continue; // solto no chao: desenhado no mundo (LooseCubes.render)
				}
				float flightU = st == LooseCubes.RETURNING ? LooseCubes.flightU(i, nowN) : 1.0f;
				float eu = smooth(flightU);

				Matrix4f f = frames[c.part.ordinal()];
				f.getScale(sc);
				float fs = sc.x;
				f.getNormalizedRotation(qFrame);

				// Posicao no corpo: centro + tremida + flutuacao suave + atraso por movimento.
				float bob = (float) Math.sin(age * 0.12f + c.phase) * 0.25f;
				f.transformPosition(c.cx + c.jx, c.cy + c.jy + bob, c.cz + c.jz, pb);
				pb.add(lagXs[i], lagYs[i], lagZs[i]);
				qBody.set(qFrame).mul(qSpin.identity().rotateXYZ(c.rx, c.ry, c.rz));

				// Modo barco: os bloquinhos saem do corpo e formam um barco (modelo do barco do jogo).
				float eb = 0.0f;
				if (bp > 0.0f) {
					eb = smooth((bp - c.phase / 6.2831855f * 0.4f) / 0.6f);
					int bi = boat.part()[i]; // 0 = casco, 1 e 2 = remos
					Matrix4f tb = bi == 0 ? boatM : boatPad[bi - 1];
					tb.transformPosition(
						boat.x()[i] + c.jx * 0.4f, boat.y()[i] + c.jy * 0.4f, boat.z()[i] + c.jz * 0.4f, pbt);
					pb.lerp(pbt, eb);
					pb.y += (float) Math.sin(Math.PI * eb) * 0.3f;
					qBoat.set(bi == 0 ? qHull : qPad[bi - 1])
						.mul(qSpin.identity().rotateXYZ(c.rx * 0.25f, c.ry * 0.25f, c.rz * 0.25f));
					qBody.slerp(qBoat, eb);
				}

				// Queda: o que nao estourou desce junto com o corpo e sobe conforme a parte de baixo volta.
				if (shActive && eb <= 0.0f && !LooseCubes.wasHit(i)) {
					pb.y -= shSink * worldPx;
				}

				// Flecha vindo: abre um buraco no corpo por onde ela vai passar.
				if (!arrowHits.isEmpty() && eb <= 0.0f) {
					openForArrows(arrowHits, pb, qBody, qSpin, c);
				}

				if (!posts.isEmpty() && eb <= 0.0f) {
					splitAroundPosts(posts, dirR, latR, upR, splitScale, pb, qBody, qSpin, c);
				}

				// Voltando ao corpo: as pecas soltas voam ate aqui, encolhendo, enquanto o bloquinho cresce.
				if (st == LooseCubes.RETURNING) {
					float appear = LooseCubes.fresh(i) ? smooth(flightU * 4.0f) : 1.0f; // os que vem de longe vao aparecendo
					float half = 0.5f * LooseCubes.PIECE_PX * c.scale * worldPx * (1.0f - eu) * appear;
					for (int j = 0; j < LooseCubes.K; j++) {
						int p = i * LooseCubes.K + j;
						entity.transformPosition(
							(float) (LooseCubes.startX(p) - ex), (float) (LooseCubes.startY(p) - ey),
							(float) (LooseCubes.startZ(p) - ez), pg);
						pg.lerp(pb, eu);
						pg.y += (float) Math.sin(Math.PI * flightU) * 0.3f;
						LooseCubes.orientation(p, qPiece);
						qPiece.slerp(qBody, eu);
						m.identity().translate(pg).rotate(qPiece);
						drawBox(vc, m, half, half, half, c.u, c.v, light);
					}
				}

				float s = c.scale * BODY_GROW * eu; // no barco os bloquinhos tem o mesmo tamanho do corpo
				if (s > 0.0f) {
					m.identity().translate(pb).rotate(qBody);
					drawBox(vc, m, c.sx * 0.5f * fs * s, c.sy * 0.5f * fs * s, c.sz * 0.5f * fs * s,
						c.u, c.v, light);
				}
			}

			// Bloquinhos extras do barco: saem do corpo e crescem ate completar o casco.
			if (bp > 0.0f) {
				final float fsx = PX * 0.9375f;
				for (int j = 0; j < boat.ex().length; j++) {
					Cube src = cubes.get(boat.esrc()[j]);
					float eb = smooth((bp - src.phase / 6.2831855f * 0.4f - 0.1f) / 0.6f);
					if (eb <= 0.0f) {
						continue;
					}
					frames[src.part.ordinal()].transformPosition(src.cx, src.cy, src.cz, pb);
					int bi = boat.epart()[j];
					Matrix4f tb = bi == 0 ? boatM : boatPad[bi - 1];
					tb.transformPosition(
						boat.ex()[j] + src.jz * 0.4f, boat.ey()[j] + src.jx * 0.4f, boat.ez()[j] + src.jy * 0.4f, pbt);
					pb.lerp(pbt, eb);
					pb.y += (float) Math.sin(Math.PI * eb) * 0.3f;
					qBoat.set(bi == 0 ? qHull : qPad[bi - 1])
						.mul(qSpin.identity().rotateXYZ(src.ry * 0.25f, src.rz * 0.25f, src.rx * 0.25f));
					m.identity().translate(pb).rotate(qBoat);
					float s = src.scale * BODY_GROW * eb;
					drawBox(vc, m, src.sx * 0.5f * fsx * s, src.sy * 0.5f * fsx * s, src.sz * 0.5f * fsx * s,
						src.u, src.v, light);
				}
			}
		};
		collector.submitCustomGeometry(new PoseStack(), type, renderer);
	}

	// ------------------------------------------------------------------ flechas

	/** Raio do buraco que se abre no corpo para a flecha passar, em blocos. */
	private static final float HOLE_RADIUS = 0.2f;

	/** Por onde uma flecha vai passar no corpo: ponto (espaco de render), direcao, e onde a flecha esta nessa linha. */
	private record Hit(Vector3f point, Vector3f dir, float arrowS, float front, float back) {}

	private static double lastHitX;
	private static double lastHitY;
	private static double lastHitZ;
	private static final Vector3f LAST_DIR = new Vector3f();
	private static float lastS;
	private static float lastSpeed;
	private static long lastHitNanos = 0L;

	/** Marca o jogador como transformado (para o servidor deixar as flechas atravessarem). */
	public static void syncState(Minecraft mc) {
		if (mc.player != null) {
			SkinDeepState.set(mc.player.getUUID(), active && progress >= 0.5f && !hiding);
		}
	}

	/**
	 * Procura flechas indo na direcao do jogador (simula a trajetoria, com gravidade) e diz por onde cada uma
	 * vai atravessar o corpo. Se uma flecha acabou de sair, o buraco continua um instante para fechar suave.
	 */
	private static List<Hit> findArrowHits(Minecraft mc, float partial, Matrix4f entity, double ex, double ey, double ez) {
		List<Hit> hits = new ArrayList<>();
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null) {
			return hits;
		}
		AABB box = player.getBoundingBox().inflate(0.25, 0.1, 0.25);
		long now = System.nanoTime();
		for (AbstractArrow arrow : mc.level.getEntitiesOfClass(AbstractArrow.class, box.inflate(24.0))) {
			Vec3 v = arrow.getDeltaMovement();
			double speed = v.length();
			if (speed < 0.3 || arrow.getOwner() == player) {
				continue; // parada no chao, ou e do proprio jogador
			}
			Vec3 pos = arrow.getPosition(partial);
			Vec3 hit = null;
			double travelled = 0.0;
			Vec3 dir = v;
			if (box.contains(pos)) {
				hit = pos; // ja esta passando pelo corpo
			} else {
				Vec3 p = pos;
				Vec3 vel = v;
				for (int k = 0; k < 60 && hit == null; k++) {
					Vec3 next = p.add(vel);
					java.util.Optional<Vec3> clip = box.clip(p, next);
					if (clip.isPresent()) {
						hit = clip.get();
						travelled += p.distanceTo(hit);
						dir = vel;
					} else {
						travelled += vel.length();
						p = next;
						vel = new Vec3(vel.x * 0.99, vel.y * 0.99 - 0.05, vel.z * 0.99);
					}
				}
			}
			if (hit == null) {
				continue;
			}
			Vector3f d = new Vector3f((float) dir.x, (float) dir.y, (float) dir.z).normalize();
			Vector3f point = new Vector3f();
			entity.transformPosition((float) (hit.x - ex), (float) (hit.y - ey), (float) (hit.z - ez), point);
			float perSecond = (float) speed * 20.0f;
			float s = (float) -travelled;
			hits.add(new Hit(point, d, s, Math.max(2.0f, perSecond * 0.3f), Math.max(1.0f, perSecond * 0.12f)));
			lastHitX = hit.x;
			lastHitY = hit.y;
			lastHitZ = hit.z;
			LAST_DIR.set(d);
			lastS = s;
			lastSpeed = perSecond;
			lastHitNanos = now;
		}
		// Acabou de passar: mantem o buraco um instante, com a flecha seguindo em frente, para ele fechar.
		if (hits.isEmpty() && lastHitNanos != 0L && now - lastHitNanos < 400_000_000L) {
			float sec = (now - lastHitNanos) / 1.0e9f;
			Vector3f point = new Vector3f();
			entity.transformPosition((float) (lastHitX - ex), (float) (lastHitY - ey), (float) (lastHitZ - ez), point);
			hits.add(new Hit(point, new Vector3f(LAST_DIR), lastS + lastSpeed * sec,
				Math.max(2.0f, lastSpeed * 0.3f), Math.max(1.0f, lastSpeed * 0.12f)));
		}
		return hits;
	}

	/** Abre um buraco no corpo em volta da linha da flecha: os bloquinhos perto dela se afastam. */
	private static void openForArrows(List<Hit> hits, Vector3f pb, Quaternionf qBody, Quaternionf tmp, Cube c) {
		for (Hit h : hits) {
			float dx = pb.x - h.point.x;
			float dy = pb.y - h.point.y;
			float dz = pb.z - h.point.z;
			float along = dx * h.dir.x + dy * h.dir.y + dz * h.dir.z; // posicao do bloquinho na linha
			float wx = dx - along * h.dir.x;
			float wy = dy - along * h.dir.y;
			float wz = dz - along * h.dir.z;
			float dist = (float) Math.sqrt(wx * wx + wy * wy + wz * wz);
			float rel = along - h.arrowS; // > 0: a flecha ainda vai chegar aqui; < 0: ja passou
			float open = rel >= 0.0f ? smooth(1.0f - rel / h.front) : smooth(1.0f + rel / h.back);
			float reach = HOLE_RADIUS * 1.8f;
			if (open <= 0.0f || dist >= reach) {
				continue;
			}
			if (dist < 1.0e-3f) { // exatamente na linha: escolhe um lado pelo proprio bloquinho
				wx = c.jx + 1.0e-3f;
				wy = c.jy;
				wz = c.jz;
				float norm = (float) Math.sqrt(wx * wx + wy * wy + wz * wz);
				wx /= norm;
				wy /= norm;
				wz /= norm;
				dist = 1.0f;
			}
			float push = open * HOLE_RADIUS * 1.3f * smooth(1.0f - dist / reach);
			pb.add(wx / dist * push, wy / dist * push, wz / dist * push);
			qBody.mul(tmp.identity().rotateXYZ(c.rx * push * 6.0f, c.ry * push * 6.0f, c.rz * push * 6.0f));
		}
	}

	// ------------------------------------------------------------------ morte

	/** Quanto tempo os bloquinhos ficam espalhados no chao depois que o jogador morre transformado. */
	private static final float DEBRIS_SECONDS = 10.0f;

	private static boolean hiding = false;

	/** Chamado todo tick: se o jogador morreu transformado, os bloquinhos estouram e se espalham pelo chao. */
	public static void tickDeath(Minecraft mc) {
		if (mc.player == null || mc.level == null) {
			return;
		}
		if (!mc.player.isDeadOrDying()) {
			hiding = false;
			return;
		}
		if (hiding || (!active && progress <= 0.0f)) {
			return;
		}
		LooseCubes.death(mc, cubesOf(mc), DEBRIS_SECONDS);
		active = false;
		progress = 0.0f;
		hiding = true; // esconde o corpo caido; so ficam os bloquinhos
		boatTarget = false;
		boatProg = 0.0f;
	}

	// ------------------------------------------------------------------ barco

	/** Tempo da transformacao corpo <-> barco, em segundos. */
	private static final float BOAT_DURATION = 1.0f;
	/** Aceleracao e arrasto do barco, por tick. A velocidade maxima e aceleracao / (1 - arrasto). */
	private static final float BOAT_ACCEL = 0.03f;
	private static final float BOAT_DRAG = 0.9f;
	private static final float BOAT_TURN_DEGREES = 4.0f;
	/** O barco usa este multiplo da quantidade de bloquinhos do corpo (os extras surgem ao virar barco). */
	private static final float BOAT_EXTRA_FACTOR = 2.0f;

	private static boolean boatTarget = false;
	private static float boatProg = 0.0f;
	private static float boatYaw = 0.0f;
	private static float boatYawPrev = 0.0f;
	private static int dryTicks = 0;
	private static final float[] paddle = new float[2];
	private static final float[] paddlePrev = new float[2];
	private static double boatVX = 0.0;
	private static double boatVZ = 0.0;
	private static double boatLastX = 0.0;
	private static double boatLastZ = 0.0;

	/** Posicao de cada bloquinho no barco (espaco dos bloquinhos, em pixels), na mesma ordem da lista. */
	/**
	 * Posicao de cada bloquinho no barco (espaco dos bloquinhos, em pixels), na mesma ordem da lista.
	 * part: 0 = casco (posicao absoluta), 1 e 2 = remo esquerdo/direito (posicao relativa ao pivo do remo).
	 * cell: tamanho de cada bloquinho do barco, em pixels.
	 */
	private record BoatLayout(float[] x, float[] y, float[] z, int[] part, float cell,
			float[] ex, float[] ey, float[] ez, int[] epart, int[] esrc) {}


	private static final BoatLayout BOAT_WIDE = buildBoat(WIDE);
	private static final BoatLayout BOAT_SLIM = buildBoat(SLIM);

	/**
	 * Todo tick: entra no modo barco ao tocar na agua transformado, e sai ao deixar a agua.
	 * No modo barco o jogador flutua na superficie e anda como um barco (W/S acelera, A/D vira).
	 */
	public static void tickBoat(Minecraft mc) {
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null) {
			boatTarget = false;
			return;
		}
		boatYawPrev = boatYaw;
		paddlePrev[0] = paddle[0];
		paddlePrev[1] = paddle[1];

		boolean inWater = player.isInWater() && !player.isPassenger() && !player.isDeadOrDying();
		if (boatTarget) {
			dryTicks = inWater ? 0 : dryTicks + 1;
			if (!active || hiding || dryTicks > 4) {
				boatTarget = false;
			}
		} else if (active && !hiding && progress >= 0.95f && inWater) {
			boatTarget = true;
			dryTicks = 0;
			boatYaw = player.getYRot();
			boatVX = player.getDeltaMovement().x;
			boatVZ = player.getDeltaMovement().z;
			boatLastX = player.getX();
			boatLastZ = player.getZ();
			boatYawPrev = boatYaw;
		}
		if (!boatTarget || !inWater) {
			return;
		}

		// Direcao: A/D giram o barco. Menus abertos nao controlam.
		boolean free = true; // com um menu aberto o jogo ja solta as teclas
		float forward = free ? (mc.options.keyUp.isDown() ? 1.0f : 0.0f) - (mc.options.keyDown.isDown() ? 0.6f : 0.0f) : 0.0f;
		float turn = free ? (mc.options.keyRight.isDown() ? 1.0f : 0.0f) - (mc.options.keyLeft.isDown() ? 1.0f : 0.0f) : 0.0f;
		boatYaw += turn * BOAT_TURN_DEGREES;
		// Remos: A/D remam com um lado, W com os dois (S rema para tras).
		float stroke = (float) Math.PI / 8.0f * (forward < 0.0f ? -1.0f : 1.0f);
		if (turn > 0.0f || forward != 0.0f) {
			paddle[0] += stroke;
		}
		if (turn < 0.0f || forward != 0.0f) {
			paddle[1] += stroke;
		}

		double rad = Math.toRadians(boatYaw);
		Vec3 v = player.getDeltaMovement();
		// Velocidade propria do barco: o empurrao de nadar do jogo e ignorado. Batendo em algo, perde velocidade.
		double moved = Math.hypot(player.getX() - boatLastX, player.getZ() - boatLastZ);
		double speed = Math.hypot(boatVX, boatVZ);
		// Margem baixa a frente (um bloco de altura livre em cima)? Entao o barco sobe na terra.
		boolean climb = false;
		if (player.horizontalCollision && forward > 0.0f) {
			AABB ahead = player.getBoundingBox().move(-Math.sin(rad) * 0.4, 1.05, Math.cos(rad) * 0.4);
			climb = mc.level.noCollision(player, ahead);
		}
		if (!climb && speed > 0.05 && moved < speed * 0.5) {
			boatVX *= 0.5;
			boatVZ *= 0.5;
		}
		boatLastX = player.getX();
		boatLastZ = player.getZ();
		boatVX = boatVX * BOAT_DRAG + -Math.sin(rad) * forward * BOAT_ACCEL;
		boatVZ = boatVZ * BOAT_DRAG + Math.cos(rad) * forward * BOAT_ACCEL;
		double vx = boatVX;
		double vz = boatVZ;

		// Flutua na superficie da agua, com uma leve subida e descida.
		double surface = waterSurface(mc, player);
		double vy = v.y * 0.5;
		if (!Double.isNaN(surface)) {
			double target = surface - 0.15 + Math.sin(player.tickCount * 0.15) * 0.02;
			vy = Math.clamp((target - player.getY()) * 0.35, -0.3, 0.3);
		}
		if (climb) {
			vy = 0.3;
		}
		player.setDeltaMovement(vx, vy, vz);
	}

	/** Altura da superficie da agua em volta do jogador, ou NaN se nao achar. */
	private static double waterSurface(Minecraft mc, LocalPlayer player) {
		double top = Double.NaN;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int by = (int) Math.floor(player.getY());
		for (int dy = -1; dy <= 2; dy++) {
			pos.set(Math.floor(player.getX()), by + dy, Math.floor(player.getZ()));
			FluidState fluid = mc.level.getFluidState(pos);
			if (fluid.is(FluidTags.WATER)) {
				double h = pos.getY() + fluid.getHeight(mc.level, pos);
				top = Double.isNaN(top) ? h : Math.max(top, h);
			}
		}
		return top;
	}

	/**
	 * Barco igual ao modelo do jogo (32 x 20 x 6 pixels): piso, parede de cada lado, proa e popa,
	 * e dois remos de 18 pixels com pa. So o formato; as cores vem da skin.
	 * O barco usa BOAT_EXTRA_FACTOR vezes mais bloquinhos que o corpo: os do corpo mais os "extras".
	 */
	private static BoatLayout buildBoat(List<Cube> cubes) {
		int n = cubes.size();
		int total = Math.round(n * BOAT_EXTRA_FACTOR);
		Random rng = new Random(77L);

		// Caixas: x0, x1, y0, y1, z0, z1, parte. (frente do barco = +Z)
		List<float[]> boxes = new ArrayList<>();
		boxes.add(new float[] {-8, 8, 0, 3, -14, 14, 0});   // piso
		boxes.add(new float[] {8, 10, 0, 6, -14, 14, 0});   // lado esquerdo
		boxes.add(new float[] {-10, -8, 0, 6, -14, 14, 0}); // lado direito
		boxes.add(new float[] {-8, 8, 0, 6, 14, 16, 0});    // proa (mais estreita)
		boxes.add(new float[] {-9, 9, 0, 6, -16, -14, 0});  // popa
		// Remos, relativos ao pivo (cabo de 18 e pa de 7 para fora).
		boxes.add(new float[] {-5, 13, -2, 0, -1, 1, 1});
		boxes.add(new float[] {8, 15, -3, 3, -1, 0, 1});
		boxes.add(new float[] {-13, 5, -2, 0, -1, 1, 2});
		boxes.add(new float[] {-15, -8, -3, 3, -1, 0, 2});

		// Divide as caixas em celulas; usa o menor tamanho de celula que ainda cabe nos bloquinhos disponiveis.
		List<float[]> cells = new ArrayList<>();
		float cell = 0.5f;
		for (; cell < 4.0f; cell += 0.05f) {
			cells = sampleBoat(boxes, cell);
			if (cells.size() <= total) {
				break;
			}
		}
		// Sobrou bloquinho: reforca o casco com copias levemente deslocadas.
		List<float[]> hull = new ArrayList<>();
		for (float[] c : cells) {
			if (c[3] == 0) {
				hull.add(c);
			}
		}
		while (cells.size() < total) {
			float[] src = hull.get(rng.nextInt(hull.size()));
			cells.add(new float[] {
				src[0] + (rng.nextFloat() - 0.5f) * cell, src[1] + (rng.nextFloat() - 0.5f) * cell,
				src[2] + (rng.nextFloat() - 0.5f) * cell, 0});
		}

		// Parte de baixo do corpo (pernas) vai para o piso; a de cima (cabeca) vai para os remos e bordas.
		Integer[] order = new Integer[n];
		for (int i = 0; i < n; i++) {
			order[i] = i;
		}
		java.util.Collections.shuffle(java.util.Arrays.asList(order), rng);
		java.util.Arrays.sort(order, (a, b) -> Float.compare(cubes.get(a).cy, cubes.get(b).cy));
		java.util.Collections.shuffle(cells, rng);
		cells.sort((a, b) -> Float.compare(a[1] + (a[3] == 0 ? 0 : 8), b[1] + (b[3] == 0 ? 0 : 8)));

		int extras = total - n;
		float[] bx = new float[n];
		float[] by = new float[n];
		float[] bz = new float[n];
		int[] part = new int[n];
		float[] ex = new float[extras];
		float[] ey = new float[extras];
		float[] ez = new float[extras];
		int[] epart = new int[extras];
		int[] esrc = new int[extras];
		// Celulas alternadas: uma fica com um bloquinho do corpo, a seguinte com um extra da mesma cor.
		int bi = 0;
		int xi = 0;
		for (int k = 0; k < total; k++) {
			float[] cl = cells.get(k);
			boolean body = (k % 2 == 0 && bi < n) || xi >= extras;
			if (body && bi < n) {
				int i = order[bi++];
				bx[i] = cl[0];
				by[i] = cl[1];
				bz[i] = cl[2];
				part[i] = (int) cl[3];
			} else if (xi < extras) {
				ex[xi] = cl[0];
				ey[xi] = cl[1];
				ez[xi] = cl[2];
				epart[xi] = (int) cl[3];
				esrc[xi] = order[Math.min(bi, n - 1)];
				xi++;
			}
		}
		return new BoatLayout(bx, by, bz, part, cell, ex, ey, ez, epart, esrc);
	}

	/** Centros das celulas (x, y, z, parte) de todas as caixas, sem repetir no casco. */
	private static List<float[]> sampleBoat(List<float[]> boxes, float cell) {
		List<float[]> out = new ArrayList<>();
		java.util.Set<String> seen = new java.util.HashSet<>();
		for (float[] b : boxes) {
			int nx = Math.max(1, Math.round((b[1] - b[0]) / cell));
			int ny = Math.max(1, Math.round((b[3] - b[2]) / cell));
			int nz = Math.max(1, Math.round((b[5] - b[4]) / cell));
			for (int i = 0; i < nx; i++) {
				for (int j = 0; j < ny; j++) {
					for (int k = 0; k < nz; k++) {
						float x = b[0] + (i + 0.5f) * (b[1] - b[0]) / nx;
						float y = b[2] + (j + 0.5f) * (b[3] - b[2]) / ny;
						float z = b[4] + (k + 0.5f) * (b[5] - b[4]) / nz;
						if (b[6] == 0 && !seen.add(Math.round(x * 4) + "," + Math.round(y * 4) + "," + Math.round(z * 4))) {
							continue;
						}
						out.add(new float[] {x, y, z, b[6]});
					}
				}
			}
		}
		return out;
	}

	// ------------------------------------------------------------ queda (desmontar)

	/** Tempo (s) que a reconstrucao leva para subir pelo corpo, e que cada bloquinho leva voando de volta. */
	private static final float SH_SPAN = 0.9f;
	private static final float SH_FLIGHT = LooseCubes.FLIGHT;

	private static boolean wasInAir = false;
	private static float fallPeak = 0.0f;
	private static long shatterStart = 0L;
	private static float shatterSeverity = 0.0f;
	private static float shatterSinkY = 0.0f;

	/**
	 * Todo tick: acompanha a queda do jogador. Ao bater no chao depois de cair de alto, a parte de baixo do
	 * corpo estoura em bloquinhos que voam, rolam e se espalham; o resto do corpo desce e, depois, tudo se
	 * reconstroi de baixo para cima.
	 */
	public static void tickFall(Minecraft mc) {
		LocalPlayer player = mc.player;
		boolean assembled = player != null && active && progress >= 0.95f && !boatTarget && !hiding && !suspended;
		if (!assembled) {
			wasInAir = false;
			fallPeak = 0.0f;
			return;
		}
		boolean air = !player.onGround() && !player.isInWater() && !player.getAbilities().flying
			&& !player.isFallFlying();
		if (air) {
			fallPeak = Math.max(fallPeak, (float) player.fallDistance);
			wasInAir = true;
		} else {
			if (wasInAir && player.onGround() && fallPeak > 3.0f) {
				// Dano de queda do jogo = distancia - 3. 20 de dano (morte) = quebra maxima.
				startShatter(mc, Math.clamp((fallPeak - 3.0f) / 17.0f, 0.1f, 1.0f));
			}
			wasInAir = false;
			fallPeak = 0.0f;
		}
	}

	/**
	 * Explosao (creeper, TNT...) perto do jogador transformado: o lado voltado para a explosao desmonta, os
	 * bloquinhos voam e caem; se as pernas forem destruidas o corpo abaixa, e depois tudo se reconstroi.
	 */
	public static void onExplosion(Minecraft mc, net.minecraft.world.phys.Vec3 center, float radius) {
		LocalPlayer player = mc.player;
		if (player == null || !(active && progress >= 0.95f && !boatTarget && !hiding)) {
			return;
		}
		double d = player.position().add(0.0, 0.9, 0.0).distanceTo(center);
		double diameter = radius * 2.0;
		if (d >= diameter) {
			return;
		}
		double impact = 1.0 - d / diameter;
		double damage = (impact * impact + impact) / 2.0 * 7.0 * diameter + 1.0;
		if (damage < 2.0) {
			return;
		}
		float sev = Math.clamp((float) damage / 20.0f, 0.1f, 1.0f);
		float sinkY = LooseCubes.blast(mc, cubesOf(mc), center, sev, shatterHold(sev), SH_SPAN);
		if (sinkY < 0.0f) {
			return;
		}
		shatterSeverity = sev;
		shatterSinkY = sinkY;
		shatterStart = System.nanoTime();
	}

	/** Altura (em pixels da skin) ate onde o corpo estoura: ~tornozelo, joelho, quadril... conforme o dano. */
	private static float shatterAffectY(float severity) {
		return 3.0f + 22.0f * (float) Math.pow(severity, 1.2);
	}

	/** Tempo no chao antes de comecar a reconstruir: quanto maior o dano, mais demora. */
	private static float shatterHold(float severity) {
		return 0.75f + 1.5f * severity;
	}

	private static void startShatter(Minecraft mc, float sev) {
		shatterSeverity = sev;
		shatterSinkY = shatterAffectY(sev);
		shatterStart = System.nanoTime();
		LooseCubes.shatter(mc, cubesOf(mc), sev, shatterAffectY(sev), shatterHold(sev), SH_SPAN);
	}


	// ------------------------------------------------- cerca / grade: o corpo se divide

	/** Poste de cerca ou grade perto do jogador, no espaco de render: base, meia-largura e altura. */
	private record Post(Vector3f base, float half, float height) {}

	private static float splitDirX = 0.0f;
	private static float splitDirZ = 1.0f;

	/** Postes passaveis (cerca/grade com 2 blocos de altura) por perto, no espaco de render. */
	private static List<Post> findPosts(Minecraft mc, Matrix4f entity, double ex, double ey, double ez) {
		List<Post> out = new ArrayList<>();
		if (mc.player == null || mc.level == null) {
			return out;
		}
		float scale = entity.transformDirection(new Vector3f(1.0f, 0.0f, 0.0f)).length();
		int bx = (int) Math.floor(ex);
		int by = (int) Math.floor(ey);
		int bz = (int) Math.floor(ez);
		BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
		for (int x = bx - 2; x <= bx + 2; x++) {
			for (int y = by - 1; y <= by + 2; y++) {
				for (int z = bz - 2; z <= bz + 2; z++) {
					bp.set(x, y, z);
					if (!SkinDeepState.isPassable(mc.level, bp)) {
						continue;
					}
					boolean fence = mc.level.getBlockState(bp).getBlock() instanceof FenceBlock;
					Vector3f base = new Vector3f();
					entity.transformPosition((float) (x + 0.5 - ex), (float) (y - ey), (float) (z + 0.5 - ez), base);
					out.add(new Post(base, (fence ? 0.125f : 0.0625f) * scale, (fence ? 1.5f : 1.0f) * scale));
				}
			}
		}
		return out;
	}

	/**
	 * O corpo continua do mesmo tamanho e com as animacoes, mas quando um poste esta no caminho os bloquinhos
	 * perto dele escorrem para um lado ou para o outro (abrindo uma passagem que comeca um pouco antes) e se
	 * juntam de novo depois. Assim ele passa pelas aberturas em volta do poste.
	 */
	private static void splitAroundPosts(List<Post> posts, Vector3f dirR, Vector3f latR, Vector3f upR, float scale,
			Vector3f pb, Quaternionf qBody, Quaternionf tmp, Cube c) {
		for (Post p : posts) {
			float rx = pb.x - p.base.x;
			float ry = pb.y - p.base.y;
			float rz = pb.z - p.base.z;
			float h = rx * upR.x + ry * upR.y + rz * upR.z;
			if (h < -0.1f * scale || h > p.height + 0.1f * scale) {
				continue;
			}
			float along = rx * dirR.x + ry * dirR.y + rz * dirR.z;
			float lat = rx * latR.x + ry * latR.y + rz * latR.z;
			float reach = 0.5f * scale;
			if (Math.abs(along) >= reach) {
				continue;
			}
			float near = 1.0f - Math.abs(along) / reach;
			float gap = p.half + (0.05f + 0.17f * smooth(near)) * scale; // abre mais perto do poste
			if (Math.abs(lat) >= gap) {
				continue;
			}
			float side = Math.abs(lat) > 1.0e-4f ? Math.signum(lat) : (c.jx >= 0.0f ? 1.0f : -1.0f);
			float push = side * gap - lat;
			pb.add(latR.x * push, latR.y * push, latR.z * push);
			float spin = Math.abs(push) / scale * 2.0f;
			qBody.mul(tmp.identity().rotateXYZ(c.rx * spin, c.ry * spin, c.rz * spin));
		}
	}

	// -------------------------------------------------------- atraso (arrasto)

	/** Quanto o corpo balanca ao parar: 0 = sem overshoot, 1 = oscila muito. */
	private static final float LAG_DAMPING = 0.45f;
	/** Deslocamento maximo de um bloquinho por causa do movimento, em blocos. */
	private static final float LAG_MAX = 0.4f;

	private static float[] lagX = new float[0];
	private static float[] lagY = new float[0];
	private static float[] lagZ = new float[0];
	private static float[] lagVX = new float[0];
	private static float[] lagVY = new float[0];
	private static float[] lagVZ = new float[0];
	private static long lagNanos = 0L;

	/**
	 * Cada bloquinho fica um pouco para tras da velocidade do jogador (mola amortecida), cada um com
	 * um atraso e uma rigidez diferentes. Ao parar, a mola faz eles passarem um pouco para frente e voltarem.
	 */
	private static void simulateLag(List<Cube> cubes) {
		if (lagX.length < cubes.size()) {
			int n = cubes.size();
			lagX = new float[n];
			lagY = new float[n];
			lagZ = new float[n];
			lagVX = new float[n];
			lagVY = new float[n];
			lagVZ = new float[n];
		}
		long now = System.nanoTime();
		float dt = lagNanos == 0L ? 0.0f : Math.min((now - lagNanos) / 1.0e9f, 0.05f);
		lagNanos = now;
		Minecraft mc = Minecraft.getInstance();
		if (dt <= 0.0f || mc.player == null) {
			return;
		}

		// Velocidade em blocos por segundo. A gravidade parado (queda minima) nao conta.
		float vx = (float) mc.player.getDeltaMovement().x * 20.0f;
		float vz = (float) mc.player.getDeltaMovement().z * 20.0f;
		float vy = (float) mc.player.getDeltaMovement().y * 20.0f;
		vy = Math.signum(vy) * Math.max(Math.abs(vy) - 2.0f, 0.0f);

		final int steps = 2;
		final float h = dt / steps;
		for (int i = 0; i < cubes.size(); i++) {
			Cube c = cubes.get(i);
			float w2 = c.omega * c.omega;
			float damp = 2.0f * LAG_DAMPING * c.omega;
			float tx = -vx * c.tau;
			float ty = -vy * c.tau;
			float tz = -vz * c.tau;
			for (int s = 0; s < steps; s++) {
				lagVX[i] += (w2 * (tx - lagX[i]) - damp * lagVX[i]) * h;
				lagVY[i] += (w2 * (ty - lagY[i]) - damp * lagVY[i]) * h;
				lagVZ[i] += (w2 * (tz - lagZ[i]) - damp * lagVZ[i]) * h;
				lagX[i] += lagVX[i] * h;
				lagY[i] += lagVY[i] * h;
				lagZ[i] += lagVZ[i] * h;
			}
			float len = (float) Math.sqrt(lagX[i] * lagX[i] + lagY[i] * lagY[i] + lagZ[i] * lagZ[i]);
			if (len > LAG_MAX) {
				float k = LAG_MAX / len;
				lagX[i] *= k;
				lagY[i] *= k;
				lagZ[i] *= k;
			}
		}
	}

	/** base * pose da parte do modelo * (pixels do bloquinho -> espaco do modelo). */
	private static Matrix4f partFrame(Matrix4f base, ModelPart part) {
		PartPose init = part.getInitialPose();
		Matrix4f m = new Matrix4f(base);
		m.translate(part.x * PX, part.y * PX, part.z * PX);
		m.rotateZYX(part.zRot, part.yRot, part.xRot);
		m.scale(part.xScale, part.yScale, part.zScale);
		m.translate(-init.x() * PX, -init.y() * PX, -init.z() * PX);
		// Espaco dos bloquinhos (y para cima, frente +Z, pes em y=0) -> espaco do modelo (y para baixo, frente -Z).
		m.scale(PX);
		m.translate(0, 24, 0).rotateX((float) Math.PI);
		return m;
	}

	// ------------------------------------------------------------------ mao

	/** Bloquinhos do braco na mao da primeira pessoa (espaco de modelo do Minecraft: y para baixo, frente em -Z). */
	public static void submitHand(PoseStack poseStack, SubmitNodeCollector collector, int light,
			Identifier texture, boolean left) {
		if (boatProg > 0.3f) {
			return; // virou barco: sem mao
		}
		Minecraft mc = Minecraft.getInstance();
		List<Cube> cubes = mc.player != null && mc.player.getSkin().model() == PlayerModelType.SLIM ? SLIM : WIDE;
		Part wanted = left ? Part.LEFT_ARM : Part.RIGHT_ARM;
		RenderType type = RenderTypes.entityCutout(texture);

		final float p = Math.clamp((progress - HAND_START) / (1.0f - HAND_START), 0.0f, 1.0f);
		final float age = mc.player != null ? mc.player.tickCount : 0;
		final float pivotX = left ? 5 : -5;
		final float zRot = left ? -0.1f : 0.1f; // inclinacao que o jogo da ao braco na mao

		collector.submitCustomGeometry(poseStack, type, (pose, vc) -> {
			Matrix4f frame = new Matrix4f(pose.pose());
			Matrix4f m = new Matrix4f();
			Quaternionf q = new Quaternionf();
			frame.scale(PX);
			frame.translate(pivotX, 2, 0).rotateZ(zRot).translate(-pivotX, -2, 0);
			// Do espaco dos bloquinhos (y para cima, frente +Z) para o espaco de modelo.
			frame.translate(0, 24, 0).rotateX((float) Math.PI);

			for (Cube c : cubes) {
				if (c.part != wanted) {
					continue;
				}
				float e = smooth((p - c.delay) / TRAVEL);
				float bob = (float) Math.sin(age * 0.12f + c.phase) * 0.25f * e;
				float k = 1.0f - e;
				m.set(frame);
				m.translate(
					c.cx + c.jx + c.hx * k,
					c.cy + c.jy + c.hy * k + bob,
					c.cz + c.jz + c.hz * k);
				q.identity().rotateXYZ(c.rx * e, c.ry * e, c.rz * e);
				m.rotate(q);
				float s = c.scale * HAND_GROW * (float) Math.sqrt(e);
				drawBox(vc, m, c.sx * 0.5f * s, c.sy * 0.5f * s, c.sz * 0.5f * s, c.u, c.v, light);
			}
		});
	}

	// ------------------------------------------------------------- desenho

	/** Desenha uma caixa centrada na origem de {@code m}, com todas as faces no mesmo texel (u, v). */
	static void drawBox(VertexConsumer vc, Matrix4f m, float hx, float hy, float hz,
			float u, float v, int light) {
		Vector3f p = new Vector3f();
		Vector3f n = new Vector3f();
		// +Z (frente)
		face(vc, m, p, n, 0, 0, 1, -hx, -hy, hz, hx, -hy, hz, hx, hy, hz, -hx, hy, hz, u, v, light);
		// -Z (tras)
		face(vc, m, p, n, 0, 0, -1, hx, -hy, -hz, -hx, -hy, -hz, -hx, hy, -hz, hx, hy, -hz, u, v, light);
		// +X
		face(vc, m, p, n, 1, 0, 0, hx, -hy, hz, hx, -hy, -hz, hx, hy, -hz, hx, hy, hz, u, v, light);
		// -X
		face(vc, m, p, n, -1, 0, 0, -hx, -hy, -hz, -hx, -hy, hz, -hx, hy, hz, -hx, hy, -hz, u, v, light);
		// +Y (topo)
		face(vc, m, p, n, 0, 1, 0, -hx, hy, hz, hx, hy, hz, hx, hy, -hz, -hx, hy, -hz, u, v, light);
		// -Y (base)
		face(vc, m, p, n, 0, -1, 0, -hx, -hy, -hz, hx, -hy, -hz, hx, -hy, hz, -hx, -hy, hz, u, v, light);
	}

	private static void face(VertexConsumer vc, Matrix4f m, Vector3f p, Vector3f n,
			float nx, float ny, float nz,
			float x1, float y1, float z1, float x2, float y2, float z2,
			float x3, float y3, float z3, float x4, float y4, float z4,
			float u, float v, int light) {
		m.transformDirection(nx, ny, nz, n).normalize();
		vertex(vc, m, p, n, x1, y1, z1, u, v, light);
		vertex(vc, m, p, n, x2, y2, z2, u, v, light);
		vertex(vc, m, p, n, x3, y3, z3, u, v, light);
		vertex(vc, m, p, n, x4, y4, z4, u, v, light);
	}

	private static void vertex(VertexConsumer vc, Matrix4f m, Vector3f p, Vector3f n,
			float x, float y, float z, float u, float v, int light) {
		m.transformPosition(x, y, z, p);
		vc.addVertex(p.x, p.y, p.z, -1, u, v, OverlayTexture.NO_OVERLAY, light, n.x, n.y, n.z);
	}

	// ------------------------------------------------------------ geometria

	private enum Part { HEAD, BODY, RIGHT_ARM, LEFT_ARM, RIGHT_LEG, LEFT_LEG }

	/**
	 * Um bloquinho. Posicao/tamanho em pixels (espaco do jogador), texel (u,v) da skin e valores aleatorios fixos:
	 * desvio/rotacao quando montado (j*, r*), posicao/rotacao no chao (g*), espalhamento na mao (h*),
	 * atraso de subida, arco e giro no ar.
	 */
	record Cube(Part part, float cx, float cy, float cz, float sx, float sy, float sz,
			float u, float v,
			float jx, float jy, float jz, float rx, float ry, float rz, float scale, float phase,
			float gx, float gz, float gax, float gay, float gaz,
			float hx, float hy, float hz,
			float delay, float lift, float sax, float say, float saz, float spinAmt,
			float tau, float omega) {}

	private static List<Cube> buildCubes(boolean slim) {
		float armW = slim ? 3 : 4;
		List<Cube> out = new ArrayList<>();
		Random rng = new Random(20260209L);
		//                  parte            x0   y0  z0  w     h   d  u   v
		addBox(out, rng, Part.HEAD,      -4, 24, -4, 8,    8, 8,  0,  0);
		addBox(out, rng, Part.BODY,      -4, 12, -2, 8,   12, 4, 16, 16);
		addBox(out, rng, Part.RIGHT_ARM, -4 - armW, 12, -2, armW, 12, 4, 40, 16);
		addBox(out, rng, Part.LEFT_ARM,   4, 12, -2, armW, 12, 4, 32, 48);
		addBox(out, rng, Part.RIGHT_LEG, -4,  0, -2, 4,   12, 4,  0, 16);
		addBox(out, rng, Part.LEFT_LEG,   0,  0, -2, 4,   12, 4, 16, 48);
		return out;
	}

	private static float rnd(Random rng) {
		return (rng.nextFloat() - 0.5f) * 2.0f;
	}

	/** Divide uma caixa da skin em celulas e cria um bloquinho para cada celula da superficie. */
	private static void addBox(List<Cube> out, Random rng, Part part,
			float x0, float y0, float z0, float w, float h, float d, float bu, float bv) {
		int nx = Math.max(1, Math.round(w / CELL));
		int ny = Math.max(1, Math.round(h / CELL));
		int nz = Math.max(1, Math.round(d / CELL));
		float sx = w / nx;
		float sy = h / ny;
		float sz = d / nz;

		for (int i = 0; i < nx; i++) {
			for (int j = 0; j < ny; j++) {
				for (int k = 0; k < nz; k++) {
					boolean surface = i == 0 || i == nx - 1 || j == 0 || j == ny - 1 || k == 0 || k == nz - 1;
					if (!surface) {
						continue;
					}
					float cx = x0 + (i + 0.5f) * sx;
					float cy = y0 + (j + 0.5f) * sy;
					float cz = z0 + (k + 0.5f) * sz;

					// Escolhe a face de fora da celula e le o texel correspondente da skin.
					float u;
					float v;
					if (k == nz - 1) { // frente (+Z)
						u = bu + d + (cx - x0);
						v = bv + d + (y0 + h - cy);
					} else if (j == ny - 1) { // topo (+Y)
						u = bu + d + (cx - x0);
						v = bv + (cz - z0);
					} else if (k == 0) { // tras (-Z)
						u = bu + 2 * d + w + (x0 + w - cx);
						v = bv + d + (y0 + h - cy);
					} else if (i == 0) { // lado direito do jogador (-X)
						u = bu + (cz - z0);
						v = bv + d + (y0 + h - cy);
					} else if (i == nx - 1) { // lado esquerdo do jogador (+X)
						u = bu + d + w + (z0 + d - cz);
						v = bv + d + (y0 + h - cy);
					} else { // base (-Y)
						u = bu + d + w + (cx - x0);
						v = bv + (cz - z0);
					}
					// Vai para o centro do texel (a skin tem 64x64 pixels).
					u = (float) (Math.floor(u) + 0.5) / 64.0f;
					v = (float) (Math.floor(v) + 0.5) / 64.0f;

					float jit = 0.2f;
					float ang = (float) Math.toRadians(32);

					// Posicao no chao: dentro de um disco em volta do jogador (em blocos).
					double gr = 0.5 + 1.1 * Math.sqrt(rng.nextDouble());
					double gt = rng.nextDouble() * Math.PI * 2;
					float gx = (float) (Math.cos(gt) * gr);
					float gz = (float) (Math.sin(gt) * gr);

					// Giro no ar: eixo aleatorio.
					float ax = rnd(rng);
					float ay = rnd(rng);
					float az = rnd(rng);
					float len = (float) Math.sqrt(ax * ax + ay * ay + az * az);
					if (len < 1.0e-3f) {
						ax = 0;
						ay = 1;
						az = 0;
						len = 1;
					}

					// Atraso: de baixo (pernas) para cima (cabeca).
					float delay = 0.30f * (cy / 32.0f) + rng.nextFloat() * 0.08f;

					out.add(new Cube(part, cx, cy, cz, sx, sy, sz, u, v,
						rnd(rng) * jit, rnd(rng) * jit, rnd(rng) * jit,
						rnd(rng) * ang, rnd(rng) * ang, rnd(rng) * ang,
						1.0f + rng.nextFloat() * 0.14f,
						rng.nextFloat() * 6.2831855f,
						gx, gz,
						rnd(rng) * 0.3f, rnd(rng) * (float) Math.PI, rnd(rng) * 0.3f,
						rnd(rng) * 8.0f, rnd(rng) * 8.0f, rnd(rng) * 8.0f,
						delay,
						0.25f + rng.nextFloat() * 0.45f,
						ax / len, ay / len, az / len,
						(rng.nextFloat() * 2.0f + 1.0f) * (float) Math.PI,
						(0.2f + rng.nextFloat() * 0.8f) * 0.09f,
						14.0f + rng.nextFloat() * 8.0f));
				}
			}
		}
	}
}
