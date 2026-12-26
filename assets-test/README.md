# assets-test

Not shipped. These files exist to verify the renderer's model path; nothing here
is in the APK (`app/src/main/assets/` is empty on purpose).

- `sports_car.glb` — Khronos ToyCar sample, CC0-1.0. 66,951 vertices, three
  meshes (body, cloth, glass) placed by node transforms with scale 0.0001.
  Used to reproduce the loader's node-transform defect.
- `boxes.glb` — hand-written 1,724-byte GLB made for one test: two 4x1x1 boxes,
  the red one at the origin and the blue one translated +1.05 in Y. If the blue
  box draws above the red one, node translation and hierarchy are correct.
- `toycar_nocloth.glb` — the same ToyCar with the Fabric node removed from the
  scene, to tell a body defect apart from a cloth-plane artefact.

To photograph one: drop the file at `app/src/main/assets/models/<name>.glb` and
run the capture with `-Dshots.model=models/<name>.glb -Dshots.screens=garage-renderer`.
