package com.example.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.player.PlayerModelType;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Prototipo do Skin Deep: o corpo do jogador local vira varios bloquinhos
 * com as cores da skin, cada um com rotacao e posicao ligeiramente diferentes.
 *
 * As cores vem da propria textura da skin: cada bloquinho usa um unico texel
 * (ponto da skin) em todas as faces, entao nao precisa ler pixels.
 */
public final class BlockBody {
	/** Tamanho aproximado de cada bloquinho, em pixels da skin. */
	private static final float CELL = 2.0f;
	private static final float PX = 1.0f / 16.0f;

	private static boolean active = false;
	private static float progress = 0.0f;

	private static final List<Cube> WIDE = buildCubes(false);
	private static final List<Cube> SLIM = buildCubes(true);

	private BlockBody() {}

	public static void toggle() {
		active = !active;
	}

	/** Chamado todo tick do cliente: anima a transicao (0 = corpo normal, 1 = bloquinhos soltos). */
	public static void tick() {
		float step = 0.1f;
		progress = Math.clamp(progress + (active ? step : -step), 0.0f, 1.0f);
	}

	public static boolean shouldReplace(AvatarRenderState state) {
		if (!active && progress <= 0.0f) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && state.id == mc.player.getId();
	}

	// ---------------------------------------------------------------- render

	public static void submit(AvatarRenderState state, PoseStack poseStack, SubmitNodeCollector collector) {
		RenderType type = RenderTypes.entityCutout(state.skin.body().texturePath());
		List<Cube> cubes = state.skin.model() == PlayerModelType.SLIM ? SLIM : WIDE;

		final float t = progress * progress * (3.0f - 2.0f * progress); // smoothstep
		final float age = state.ageInTicks;
		final float headYaw = state.yRot;
		final float headPitch = state.xRot;
		final float walkPos = state.walkAnimationPos * 0.6662f;
		final float walkSpeed = state.walkAnimationSpeed;
		final int light = state.lightCoords;

		poseStack.pushPose();
		poseStack.mulPose(Axis.YP.rotationDegrees(-state.bodyRot));
		collector.submitCustomGeometry(poseStack, type, (pose, vc) -> {
			Matrix4f m = new Matrix4f();
			Matrix4f part = new Matrix4f();
			Quaternionf q = new Quaternionf();
			Vector3f p = new Vector3f();
			Vector3f n = new Vector3f();
			for (Cube c : cubes) {
				part.set(pose.pose());
				part.scale(PX);
				applyPartMotion(part, c.part, headYaw, headPitch, walkPos, walkSpeed);

				// Posicao: centro da celula + tremida aleatoria + flutuacao suave.
				float bob = (float) Math.sin(age * 0.12f + c.phase) * 0.25f;
				m.set(part);
				m.translate(
					c.cx + c.jx * t,
					c.cy + c.jy * t + bob * t,
					c.cz + c.jz * t);
				q.identity().rotateXYZ(c.rx * t, c.ry * t, c.rz * t);
				m.rotate(q);

				float s = 1.0f + (c.scale - 1.0f) * t;
				float hx = c.sx * 0.5f * s;
				float hy = c.sy * 0.5f * s;
				float hz = c.sz * 0.5f * s;
				drawBox(vc, m, p, n, hx, hy, hz, c.u, c.v, light);
			}
		});
		poseStack.popPose();
	}

	private static void applyPartMotion(Matrix4f m, Part part, float headYaw, float headPitch, float walkPos, float walkSpeed) {
		switch (part) {
			case HEAD -> {
				m.translate(0, 24, 0);
				m.rotateY((float) Math.toRadians(-headYaw));
				m.rotateX((float) Math.toRadians(headPitch));
				m.translate(0, -24, 0);
			}
			case RIGHT_ARM -> swing(m, -6, 22, (float) Math.cos(walkPos + Math.PI) * walkSpeed);
			case LEFT_ARM -> swing(m, 6, 22, (float) Math.cos(walkPos) * walkSpeed);
			case RIGHT_LEG -> swing(m, -2, 12, (float) Math.cos(walkPos) * 1.4f * walkSpeed);
			case LEFT_LEG -> swing(m, 2, 12, (float) Math.cos(walkPos + Math.PI) * 1.4f * walkSpeed);
			default -> {}
		}
	}

	private static void swing(Matrix4f m, float px, float py, float angle) {
		m.translate(px, py, 0);
		m.rotateX(angle);
		m.translate(-px, -py, 0);
	}

	/** Desenha uma caixa centrada na origem de {@code m}, com todas as faces no mesmo texel (u, v). */
	private static void drawBox(VertexConsumer vc, Matrix4f m, Vector3f p, Vector3f n,
			float hx, float hy, float hz, float u, float v, int light) {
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

	/** Um bloquinho: posicao/tamanho em pixels (espaco do jogador), texel (u,v) da skin e desvios aleatorios. */
	private record Cube(Part part, float cx, float cy, float cz, float sx, float sy, float sz,
			float u, float v,
			float jx, float jy, float jz, float rx, float ry, float rz, float scale, float phase) {}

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

					float jit = 0.35f;
					float ang = (float) Math.toRadians(32);
					out.add(new Cube(part, cx, cy, cz, sx, sy, sz, u, v,
						(rng.nextFloat() - 0.5f) * 2 * jit,
						(rng.nextFloat() - 0.5f) * 2 * jit,
						(rng.nextFloat() - 0.5f) * 2 * jit,
						(rng.nextFloat() - 0.5f) * 2 * ang,
						(rng.nextFloat() - 0.5f) * 2 * ang,
						(rng.nextFloat() - 0.5f) * 2 * ang,
						0.82f + rng.nextFloat() * 0.16f,
						rng.nextFloat() * 6.2831855f));
				}
			}
		}
	}
}
