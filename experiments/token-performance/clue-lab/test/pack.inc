                        // Proof only. Preserve all of the host's legality, pricing and offered-map behavior.
                        // Only factor common data from plain entries with the exact known Clue action.
                        if ("ActivateAbility".equals(type) && kind != null && z == ZoneType.Battlefield
                                && c.isToken() && "Clue Token".equals(c.getName()) && c.isArtifact() && !c.isCreature()
                                && c.getOwner() == me && c.getController() == me
                                && !c.isFaceDown() && !c.isPhasedOut() && !c.isAttachedToEntity()
                                && c.getAttachedCards().isEmpty() && c.getCounters().isEmpty()
                                && c.getChimeraStackCount() == 1 && c.getId() >= 0 && sa.getId() >= 0
                                && !sa.isManaAbility() && sa.isActivatedAbility() && sa.getHostCard() == c
                                && sa.getSubAbility() == null && sa.getApi() == forge.game.ability.ApiType.Draw
                                && "{2}, Sacrifice this token: Draw a card.".equals(label)
                                && ordinaryAbility(c, sa)) {
                            menu.add(new ClueMenu.Key(this.me, label, c.isTapped(), affordable, kind),
                                    legal.length() + menu.total(), c.getId(), sa.getId());
                            continue;
                        }
